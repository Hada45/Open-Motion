#!/usr/bin/env python3
import argparse
import struct
from pathlib import Path

import numpy as np
from beat_this.inference import load_model

FRONT, MAIN, BLOCKS, HEAD = 137, 1500, 12, 32
OUT = Path(__file__).resolve().parent.parent / "shared/assets/beats"
ORDER = np.concatenate([np.arange(0, HEAD, 2), np.arange(1, HEAD, 2)])
TURNS = 1 / (10000 ** (np.arange(0, HEAD, 2) / HEAD))
ADD, SUB, MUL = 0, 1, 2


def half(a):
    b = np.asarray(a, "f4").ravel().astype("<f2").tobytes()
    return struct.pack("<I", 0x01306B47) + b + b"\0" * ((4 - len(b) % 4) % 4)


class Net:
    def __init__(self, state, width, rows, blocks=1):
        self.state, self.blocks, self.data, self.count = state, blocks, bytearray(), 0
        self.layers = [("Input", [], ["in"], [(0, width), (1, rows)])]

    def layer(self, kind, inputs, params=(), outputs=1, weights=b""):
        names = ["b%d" % (self.count + i + 1) for i in range(outputs)]
        self.count += outputs
        self.layers.append((kind, list(inputs), names, list(params) + [(31, 128)]))
        self.data += weights
        return names[0] if outputs == 1 else names

    def linear(self, x, weight, bias=None):
        n, k = weight.shape
        return self.layer("Gemm", [x], [(3, 1), (5, 1), (6, 1), (8, n), (9, k), (10, -1 if bias is None else 4)],
                          weights=half(weight) + (b"" if bias is None else half(bias)))

    def table(self, a, w, h=None, c=None):
        size = [(0, w)] + ([(1, h)] if h else []) + ([(2, c)] if c else [])
        return self.layer("MemoryData", [], size + [(21, 0)], weights=half(a))

    def two(self, op, a, b):
        return self.layer("BinaryOp", [a, b], [(0, op)])

    def reshape(self, x, *size):
        return self.layer("Reshape", [x], list(enumerate(size)))

    def permute(self, x, order):
        return self.layer("Permute", [x], [(0, order)])

    def cut(self, x, sizes, axis):
        return self.layer("Slice", [x], [(-23300, [len(sizes)] + sizes), (1, axis)], len(sizes))

    def join(self, parts, axis):
        return self.layer("Concat", parts, [(0, axis)])

    def gelu(self, x):
        return self.layer("GELU", [x], [(0, 1)])

    def unit(self, x, dim):
        square = self.layer("Gemm", [self.two(MUL, x, x)], [(3, 1), (5, 1), (6, 1), (8, 1), (9, dim), (10, 0)], weights=half(np.ones(dim)) + half([1e-7]))
        return self.two(MUL, x, self.layer("UnaryOp", [square], [(0, 6)]))

    def turns(self, rows):
        a = np.arange(rows)[:, None] * TURNS[None]
        return self.table(np.cos(a), HEAD // 2, rows, 1), self.table(np.sin(a), HEAD // 2, rows, 1)

    def turned(self, x, turns):
        a, b = self.cut(x, [HEAD // 2] * 2, -1)
        c, s = turns
        return self.join([self.two(SUB, self.two(MUL, a, c), self.two(MUL, b, s)), self.two(ADD, self.two(MUL, a, s), self.two(MUL, b, c))], -1)

    def attention(self, x, name, dim, groups, rows, turns):
        heads, n = dim // HEAD, groups * rows
        y = self.unit(x, dim)
        gamma = self.state[name + "norm.gamma"] * dim ** 0.5
        weight = (self.state[name + "to_qkv.weight"] * gamma).reshape(3, heads, HEAD, dim).copy()
        weight[0], weight[1] = weight[0][:, ORDER] * HEAD ** -0.5, weight[1][:, ORDER]
        parts = self.cut(self.linear(y, weight.reshape(3 * dim, dim)), [dim] * 3, -1)
        if heads > 1:
            parts = [self.permute(self.reshape(p, HEAD, heads, n), 2) for p in parts]
        q, k, v = [self.reshape(p, HEAD, rows, groups * heads) for p in parts]
        q, k = self.turned(q, turns), self.turned(k, turns)

        def look(q, k, v):
            share = self.layer("Softmax", [self.layer("MatMul", [q, k], [(0, 1)])], [(0, -1), (1, 1)])
            return self.layer("MatMul", [share, v])

        if self.blocks > 1:
            each = [self.cut(p, [1] * (groups * heads), 0) for p in (q, k, v)]
            z = self.join([self.join([look(a, b, c) for a in self.cut(q, [rows // self.blocks] * self.blocks, 1)], 1) for q, b, c in zip(*each)], 0)
        else:
            z = look(q, k, v)
        gate = self.layer("Sigmoid", [self.linear(y, self.state[name + "to_gates.weight"] * gamma, self.state[name + "to_gates.bias"])])
        if heads == 1:
            z = self.two(MUL, self.reshape(z, HEAD, n), gate)
        else:
            z = self.reshape(self.two(MUL, self.permute(self.reshape(z, HEAD, n, heads), 2), self.reshape(gate, 1, heads, n)), dim, n)
        return self.two(ADD, x, self.linear(z, self.state[name + "to_out.0.weight"]))

    def forward(self, x, name):
        gamma = self.state[name + "net.0.gamma"]
        y = self.linear(self.unit(x, len(gamma)), self.state[name + "net.1.weight"] * gamma * len(gamma) ** 0.5, self.state[name + "net.1.bias"])
        return self.two(ADD, x, self.linear(self.gelu(y), self.state[name + "net.4.weight"], self.state[name + "net.4.bias"]))

    def scale(self, name):
        s = self.state[name + "weight"] / np.sqrt(self.state[name + "running_var"] + 1e-5)
        return s, self.state[name + "bias"] - self.state[name + "running_mean"] * s

    def conv(self, x, name, norm, height):
        s, bias = self.scale(name + norm)
        weight = self.state[name + "conv2d.weight"] * s[:, None, None, None]
        size = [(0, weight.shape[0]), (1, 3), (11, height), (3, 1), (13, height), (4, 1), (14, 0), (5, 1), (6, weight.size)]
        return self.gelu(self.layer("Convolution", [x], size, weights=half(weight) + np.asarray(bias, "<f4").tobytes()))

    def save(self, name, last):
        uses = {}
        for _, inputs, _, _ in self.layers:
            for a in inputs:
                uses[a] = uses.get(a, 0) + 1
        done, copies = [], {}
        for kind, inputs, outputs, params in self.layers:
            done.append((kind, [copies[a].pop(0) if a in copies else a for a in inputs], ["out" if a == last else a for a in outputs], params))
            for a in outputs:
                if uses.get(a, 0) > 1:
                    copies[a] = ["%s_%d" % (a, i) for i in range(uses[a])]
                    done.append(("Split", [a], list(copies[a]), []))
        lines = ["7767517", "%d %d" % (len(done), sum(len(o) for _, _, o, _ in done))]
        for i, (kind, inputs, outputs, params) in enumerate(done):
            values = ["%d=%s" % (k, ",".join(map(str, v)) if isinstance(v, list) else v) for k, v in params]
            lines.append(" ".join([kind, "l%d" % i, str(len(inputs)), str(len(outputs))] + inputs + outputs + values))
        OUT.mkdir(parents=True, exist_ok=True)
        (OUT / (name + ".param")).write_text("\n".join(lines) + "\n")
        (OUT / (name + ".weights")).write_bytes(bytes(self.data))


def front(state):
    net = Net(state, 128, FRONT)
    s, bias = net.scale("frontend.stem.bn1d.")
    x = net.permute("in", 1)
    x = net.two(ADD, net.two(MUL, x, net.table(s, 1, 128)), net.table(bias, 1, 128))
    x = net.conv(net.reshape(x, FRONT, 128, 1), "frontend.stem.", "bn2d.", 4)
    turns, bands, dim = net.turns(FRONT), 32, 32
    for i in range(3):
        name = "frontend.blocks.%d." % i
        y = net.reshape(net.permute(x, 5), dim, bands * FRONT)
        y = net.forward(net.attention(y, name + "partial.attnF.", dim, FRONT, bands, net.turns(bands)), name + "partial.ffF.")
        y = net.reshape(net.permute(net.reshape(y, dim, bands, FRONT), 2), dim, FRONT * bands)
        y = net.forward(net.attention(y, name + "partial.attnT.", dim, bands, FRONT, turns), name + "partial.ffT.")
        x = net.conv(net.permute(net.reshape(y, dim, FRONT, bands), 4), name, "norm.", 2)
        dim, bands = dim * 2, bands // 2
    x = net.reshape(net.permute(x, 4), dim * bands, FRONT)
    net.save("front", net.linear(x, state["frontend.linear.weight"], state["frontend.linear.bias"]))


def main(state):
    net = Net(state, 128, MAIN, BLOCKS)
    x, turns = "in", net.turns(MAIN)
    for i in range(6):
        name = "transformer_blocks.layers.%d." % i
        x = net.forward(net.attention(x, name + "0.", 128, 1, MAIN, turns), name + "1.")
    weight = state["task_heads.beat_downbeat_lin.weight"] * state["transformer_blocks.norm.gamma"] * 128 ** 0.5
    net.save("main", net.linear(net.unit(x, 128), weight, state["task_heads.beat_downbeat_lin.bias"]))


if __name__ == "__main__":
    args = argparse.ArgumentParser(description="Writes shared/assets/beats from a checkpoint of Beat This! (MIT, https://github.com/CPJKU/beat_this). "
                                   "Needs: pip install torch beat-this. front: 137 log-mel frames in, 128 features per frame out. "
                                   "main: 1500 feature rows in, two values per frame out (beat without the first of a bar, first beat of a bar).")
    args.add_argument("checkpoint", nargs="?", default="small0")
    weights = {k: v.detach().double().numpy() for k, v in load_model(args.parse_args().checkpoint).eval().state_dict().items()}
    front(weights)
    main(weights)
