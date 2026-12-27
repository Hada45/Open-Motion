(function (root) {
  "use strict";

  var LATEST_FROM = 13;
  var COMPATIBLE_FROM = 8;

  function norm(value) {
    return String(value == null ? "" : value)
      .toLowerCase()
      .normalize("NFKD")
      .replace(/[̀-ͯ]/g, "")
      .replace(/\+/g, " plus ")
      .replace(/[^a-z0-9]+/g, " ")
      .replace(/\s+/g, " ")
      .trim();
  }

  function squash(value) {
    return norm(value).replace(/ /g, "");
  }

  function androidMajor(version) {
    var match = /^(\d+)/.exec(String(version || "").trim());
    var major = match ? parseInt(match[1], 10) : 0;
    return major > 0 ? major : null;
  }

  function modelFromUserAgent(ua) {
    var match = /Android\s[\d.]+;\s*([^;)]+)/.exec(ua || "");
    if (!match) return null;
    var model = match[1].replace(/\sBuild\/.*$/, "").trim();
    return model && !/^(K|Mobile|Tablet|wv)$/i.test(model) ? model : null;
  }

  function detect(nav) {
    var ua = nav.userAgent || "";
    var data = nav.userAgentData;
    if (data) {
      if (data.platform === "Android") {
        return Promise.resolve(data.getHighEntropyValues ? data.getHighEntropyValues(["platformVersion", "model"]) : {})
          .catch(function () { return {}; })
          .then(function (hints) {
            hints = hints || {};
            return { platform: "android", android: androidMajor(hints.platformVersion), model: String(hints.model || "").trim() || null };
          });
      }
      if (data.platform === "iOS") return Promise.resolve({ platform: "ios", android: null, model: null });
      return Promise.resolve({ platform: "desktop", os: computerOs(data.platform + " " + ua), arm: /aarch64|arm/i.test(ua), android: null, model: null });
    }
    if (/iPhone|iPad|iPod/.test(ua) || (nav.platform === "MacIntel" && nav.maxTouchPoints > 1)) {
      return Promise.resolve({ platform: "ios", android: null, model: null });
    }
    if (/Android\s+\d/.test(ua)) {
      var reduced = /\(Linux; Android 10; K\)/.test(ua);
      var match = /Android\s+(\d+)/.exec(ua);
      return Promise.resolve({
        platform: "android",
        android: reduced ? null : androidMajor(match[1]),
        model: reduced ? null : modelFromUserAgent(ua)
      });
    }
    return Promise.resolve({ platform: "desktop", os: computerOs(ua), arm: /aarch64|arm/i.test(ua), android: null, model: null });
  }

  function computerOs(text) {
    if (/CrOS|Chrome OS|ChromeOS/i.test(text)) return "chromeos";
    if (/Windows/i.test(text)) return "windows";
    if (/Mac/i.test(text)) return "mac";
    if (/Linux/i.test(text)) return "linux";
    return null;
  }

  function buildIndex(devices) {
    return devices.map(function (d) {
      var variants = [];
      [d.name].concat(d.aliases || []).forEach(function (name) {
        [norm(name), norm(d.brand + " " + name)].forEach(function (v) {
          if (v && variants.indexOf(v) < 0) variants.push(v);
        });
      });
      return {
        device: d,
        names: variants,
        tokens: variants.map(function (v) { return v.split(" "); }),
        squashed: variants.map(function (v) { return v.replace(/ /g, ""); }),
        codes: (d.modelCodes || []).map(function (code) {
          return { text: squash(code.replace(/\*$/, "")), prefix: /\*$/.test(code) };
        })
      };
    });
  }

  function scoreEntry(entry, q) {
    var best = 0;
    var codeLike = /[a-z]/.test(q.squash) && /[0-9]/.test(q.squash) && q.squash.length >= 4;
    entry.codes.forEach(function (code) {
      if (!code.text || !codeLike) return;
      if (q.squash === code.text) best = Math.max(best, 100);
      else if (code.prefix && q.squash.indexOf(code.text) === 0) best = Math.max(best, 96);
      else if (!code.prefix && code.text.length >= 6 && q.squash.indexOf(code.text) === 0) best = Math.max(best, 92);
      else if (q.squash.length >= 5 && code.text.indexOf(q.squash) === 0) best = Math.max(best, 72);
    });
    entry.names.forEach(function (name, i) {
      var tokens = entry.tokens[i];
      if (name === q.norm) {
        best = Math.max(best, 94);
      } else if (entry.squashed[i] === q.squash) {
        best = Math.max(best, 92);
      } else if (q.tokens.every(function (t) {
        return tokens.some(function (x) { return /^[0-9]+$/.test(t) ? x === t : x.indexOf(t) === 0; });
      })) {
        best = Math.max(best, 80 - Math.min((tokens.length - q.tokens.length) * 3, 25));
      } else if (q.squash.length >= 3 && entry.squashed[i].indexOf(q.squash) >= 0) {
        best = Math.max(best, 58);
      }
    });
    return best;
  }

  function search(index, query, limit) {
    var q = { norm: norm(query), squash: squash(query) };
    q.tokens = q.norm ? q.norm.split(" ") : [];
    if (q.squash.length < 2) return [];
    var scored = index.map(function (entry) { return { device: entry.device, score: scoreEntry(entry, q) }; })
      .filter(function (r) { return r.score >= 55; });
    scored.sort(function (a, b) {
      return b.score - a.score || (b.device.year || 0) - (a.device.year || 0) || a.device.name.length - b.device.name.length;
    });
    var floor = scored.length ? Math.max(55, scored[0].score - 40) : 55;
    return scored.filter(function (r) { return r.score >= floor; }).slice(0, limit || 6);
  }

  function findByModelCode(index, model) {
    if (!model) return [];
    var hits = search(index, model, 6).filter(function (r) { return r.score >= 92; });
    if (!hits.length) return [];
    return hits.filter(function (r) { return r.score === hits[0].score; }).map(function (r) { return r.device; });
  }

  function deviceNames(devices) {
    var names = [];
    devices.forEach(function (d) {
      var full = d.name.toLowerCase().indexOf(d.brand.toLowerCase()) === 0 ? d.name : d.brand + " " + d.name;
      if (names.indexOf(full) < 0) names.push(full);
    });
    return names.join(" or ");
  }

  function recommend(env, device) {
    if (env.platform === "ios") return { kind: "ios" };
    if (env.platform !== "android") return env.os === "chromeos" ? { kind: "chromebook", arm: !!env.arm } : { kind: "desktop", os: env.os || null, arm: !!env.arm };
    var bits = device && device.arm64 === false ? 32 : 64;
    if (env.android == null) return bits === 32 && device.tier === "compatible" ? { kind: "compatible", device: device, android: null, bits: 32 } : { kind: "unknown", device: device };
    if (env.android >= LATEST_FROM && bits === 64) return { kind: "latest", device: device, android: env.android };
    if (env.android >= COMPATIBLE_FROM) return { kind: "compatible", device: device, android: env.android, bits: bits };
    return { kind: "old", device: device, android: env.android };
  }

  function verdict(device) {
    var tier = device.tier;
    var launch = device.launchAndroid;
    var max = device.maxAndroid;
    var reason;
    if (tier === "compatible" && device.arm64 === false) {
      reason = "It has a 32-bit system, so it needs the 32-bit Compatible version (Android 8 or newer). The other files need a 64-bit phone.";
    } else if (tier === "latest" && launch >= LATEST_FROM) {
      reason = "It came with Android " + launch + ", so it should run the Latest version.";
    } else if (tier === "latest") {
      reason = "It came with Android " + launch + " and can be updated to Android " + max + ". Once it runs Android 13 or newer it should run the Latest version. Until then, use the Compatible version.";
    } else if (tier === "compatible") {
      reason = "Its newest Android version is " + max + ", so it should work with the Compatible version (Android 8 to 12). It cannot run the Latest version, which needs Android 13 or newer.";
    } else {
      reason = "Its newest Android version is " + max + " and AbsentMotion needs Android 8 or newer.";
    }
    if (tier !== "unsupported" && device.vulkan11 === false) reason += " Its graphics chip has no Vulkan 1.1, so AbsentMotion draws with OpenGL there: everything works except AI Smooth, AI Enhance, AI background removal 2.0 and Optical flow High, and the preview is slower.";
    var ai = { great: "AI features (captions, background removal) should run fast.", good: "AI features should run at a reasonable speed.", slow: "AI features will probably be slow here; short clips are fine." }[device.aiClass];
    return { tier: tier, reason: reason, ai: tier === "unsupported" ? "" : ai };
  }

  var api = {
    norm: norm, squash: squash, androidMajor: androidMajor, modelFromUserAgent: modelFromUserAgent, detect: detect,
    buildIndex: buildIndex, search: search, findByModelCode: findByModelCode, deviceNames: deviceNames, recommend: recommend, verdict: verdict
  };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  root.AmSite = api;
  if (typeof document === "undefined") return;

  function el(tag, attrs, kids) {
    var node = document.createElement(tag);
    Object.keys(attrs || {}).forEach(function (key) {
      if (key === "text") node.textContent = attrs[key];
      else node.setAttribute(key, attrs[key]);
    });
    (kids || []).forEach(function (kid) { node.appendChild(typeof kid === "string" ? document.createTextNode(kid) : kid); });
    return node;
  }

  function loadDevices() {
    return fetch("data/devices.json").then(function (r) { return r.ok ? r.json() : []; }).catch(function () { return []; });
  }

  function fillRecommendation(box, env, devices, rec) {
    var device = devices[0] || null;
    var link = function (id) { var a = document.getElementById(id); return a ? a.getAttribute("href") : "#all"; };
    var version = box.getAttribute("data-version");
    var name = devices.length ? deviceNames(devices) : null;
    var seen = name ? "We think this is a " + name + (env.android ? " running Android " + env.android : "") + "." : (env.android ? "Your phone seems to run Android " + env.android + "." : "");
    var kids = [];
    var heading;
    var actions = [];
    var verdictInfo = device ? verdict(device) : null;
    switch (rec.kind) {
      case "latest":
        heading = "AbsentMotion " + version + " should work on your phone";
        kids.push(el("p", { text: seen + " The Latest version needs Android 13 or newer, and it should run on it." }));
        actions.push(el("a", { "class": "btn big", href: link("dl-foss") }, ["Download for your phone", el("span", { "class": "sub", text: "Latest, Android 13 or newer, " + version })]));
        if (verdictInfo && verdictInfo.ai) kids.push(el("p", { "class": "small", text: verdictInfo.ai }));
        break;
      case "compatible":
        var narrow = rec.bits === 32;
        var file = narrow ? "dl-compatible32" : "dl-compatible";
        var needs = narrow ? " This phone has a 32-bit system, so it needs the 32-bit Compatible version" : " Android 8 to 12 needs the Compatible version";
        if (!link(file)) {
          heading = "The version for your phone is coming soon";
          kids.push(el("p", { text: seen + needs + ", which comes with the next update. Check back here soon." }));
          kids.push(el("p", { "class": "small" }, [el("a", { href: "compatible", text: "What the Compatible version is" }), "."]));
          break;
        }
        heading = narrow ? "Get the 32-bit Compatible version" : "Get the Compatible version";
        kids.push(el("p", { text: seen + needs + "." }));
        actions.push(el("a", { "class": "btn big", href: link(file) }, [narrow ? "Download 32-bit Compatible version" : "Download Compatible version", el("span", { "class": "sub", text: (narrow ? "32-bit, Android 8 or newer, " : "Android 8 to 12, ") + version })]));
        kids.push(el("p", { "class": "small" }, ["Some features are left out of this version. ", el("a", { href: "compatible", text: "See which ones" }), ". If the phone is updated to Android 13 or newer later, the Latest version is the one to use."]));
        if (verdictInfo && verdictInfo.ai) kids.push(el("p", { "class": "small", text: verdictInfo.ai }));
        break;
      case "old":
        heading = "This phone is too old for AbsentMotion";
        kids.push(el("p", { text: "Your phone runs Android " + env.android + ". AbsentMotion needs Android 8 or newer (Android 13 or newer for the Latest version)." }));
        kids.push(el("p", { text: "If you have another phone, open this page on it or pick a download from the list below." }));
        break;
      case "unknown":
        heading = "Which Android version do you have?";
        kids.push(el("p", { text: (name ? "We think this is a " + name + ", but " : "") + "your browser does not tell us the Android version. Open Settings, About phone, Android version." }));
        actions.push(el("a", { "class": "btn", href: link("dl-foss"), text: "Android 13 or newer: Latest" }));
        if (link("dl-compatible")) actions.push(el("a", { "class": "btn alt", href: link("dl-compatible"), text: "Android 8 to 12: Compatible" }));
        break;
      case "ios":
        heading = "AbsentMotion for iPhone and iPad";
        kids.push(el("p", { text: "The same app, for iOS and iPadOS 17 or newer. The file is not from the App Store, so install it with a sideloading app such as AltStore, SideStore, Sideloadly or Feather." }));
        actions.push(el("a", { "class": "btn big", href: link("dl-ios") }, ["Download for iPhone and iPad", el("span", { "class": "sub", text: ".ipa, " + version })]));
        break;
      case "chromebook":
        heading = "AbsentMotion for your Chromebook";
        kids.push(el("p", { text: "Chromebooks run the Android app. " + (rec.arm ? "This one has an ARM chip, so it uses the phone file." : "Chromebooks with an Intel or AMD chip have their own file.") + " Chromebooks from the last few years run Android 13 or newer; older ones use the Compatible file." }));
        if (rec.arm) {
          actions.push(el("a", { "class": "btn big", href: link("dl-foss") }, ["Download for your Chromebook", el("span", { "class": "sub", text: "Latest, Android 13 or newer, " + version })]));
          if (link("dl-compatible") !== "#all") actions.push(el("a", { "class": "btn alt", href: link("dl-compatible"), text: "Android 9 to 12: Compatible" }));
        } else {
          actions.push(el("a", { "class": "btn big", href: link("dl-foss-x86") }, ["Download for your Chromebook", el("span", { "class": "sub", text: "Intel or AMD, Android 13 or newer, " + version })]));
          actions.push(el("a", { "class": "btn alt", href: link("dl-compatible-x86"), text: "Android 9 to 12: Compatible" }));
        }
        break;
      case "desktop":
        if (rec.os === "mac" && link("dl-mac-arm64") !== "#all") {
          heading = "AbsentMotion for Mac";
          kids.push(el("p", { text: "Pick the file for your Mac's chip: Apple silicon (M1 or newer) or Intel. The first time, macOS asks you to allow it in System Settings, Privacy & Security, Open Anyway." }));
          actions.push(el("a", { "class": "btn big", href: link("dl-mac-arm64") }, ["Download for Apple silicon", el("span", { "class": "sub", text: "M1 or newer, macOS 11 or newer, " + version })]));
          actions.push(el("a", { "class": "btn alt", href: link("dl-mac-x64"), text: "Mac with an Intel chip" }));
          break;
        }
        if (rec.os === "windows" && link("dl-windows") !== "#all") {
          heading = "AbsentMotion for Windows";
          kids.push(el("p", { text: "For 64-bit Windows 10 and 11. If your browser says the file isn't commonly downloaded, keep it. If Windows says it protected your PC, choose More info, then Run anyway." }));
          actions.push(el("a", { "class": "btn big", href: link("dl-windows") }, ["Download for Windows", el("span", { "class": "sub", text: "Installer (.exe), " + version })]));
          break;
        }
        if (rec.os === "linux" && link("dl-linux-x86_64-appimage") !== "#all") {
          var chip = rec.arm ? "arm64" : "x86_64";
          heading = "AbsentMotion for Linux";
          kids.push(el("p", { text: "For " + (rec.arm ? "ARM (arm64)" : "Intel or AMD (x86_64)") + " computers with glibc 2.35 or newer: Ubuntu 22.04, Debian 12 and later. The AppImage runs without installing, the .deb installs on Ubuntu and Debian, and the .tar.gz installs for your user on any distribution." }));
          actions.push(el("a", { "class": "btn big", href: link("dl-linux-" + chip + "-appimage") }, ["Download AppImage", el("span", { "class": "sub", text: chip + ", " + (link("dl-linux-" + chip + "-appimage").match(/download\/v([\d.]+)/) || [0, version])[1] })]));
          actions.push(el("a", { "class": "btn alt", href: link("dl-linux-" + chip + "-deb"), text: ".deb" }));
          actions.push(el("a", { "class": "btn alt", href: link("dl-linux-" + chip + "-tar"), text: ".tar.gz" }));
          break;
        }
      default:
        heading = "Open this page on your Android phone";
        kids.push(el("p", { text: "AbsentMotion is an Android app, and this looks like a computer. On your phone, this page will pick the right file for it. You can also see every download below." }));
        var copy = el("button", { "class": "btn", type: "button", text: "Copy this page's link" });
        copy.addEventListener("click", function () {
          var done = function () { copy.textContent = "Link copied"; };
          if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(location.href.split("#")[0]).then(done, function () { copy.textContent = "Copy it from the address bar"; });
          else copy.textContent = "Copy it from the address bar";
        });
        actions.push(copy);
    }
    box.textContent = "";
    box.appendChild(el("h2", { text: heading }));
    kids.slice(0, 1).forEach(function (k) { box.appendChild(k); });
    if (actions.length) box.appendChild(el("div", { "class": "actions" }, actions));
    box.appendChild(el("p", { "class": "changes" }, [el("a", { href: "changelog", text: "Changelog" })]));
    kids.slice(1).forEach(function (k) { box.appendChild(k); });
  }

  function initDownload() {
    var box = document.getElementById("rec");
    if (!box) return;
    var settled = false;
    var fallback = setTimeout(function () {
      if (!settled) fillRecommendation(box, { platform: "android", android: null, model: null }, [], { kind: "unknown" });
    }, 2000);
    detect(navigator).then(function (env) {
      if (!env.model) return { env: env, devices: [] };
      return loadDevices().then(function (devices) {
        return { env: env, devices: findByModelCode(buildIndex(devices), env.model) };
      });
    }).then(function (found) {
      settled = true;
      clearTimeout(fallback);
      fillRecommendation(box, found.env, found.devices, recommend(found.env, found.devices[0] || null));
    }).catch(function () {
      settled = true;
      clearTimeout(fallback);
      fillRecommendation(box, { platform: "android", android: null, model: null }, [], { kind: "unknown" });
    });
  }

  function initEffects() {
    var tools = document.getElementById("fx-tools");
    if (!tools) return;
    tools.hidden = false;
    var jump = document.querySelector(".jump");
    if (jump) jump.hidden = true;
    var sections = [].slice.call(document.querySelectorAll(".fx-cat"));
    var chips = document.getElementById("fx-chips");
    var input = document.getElementById("fxq");
    var count = document.getElementById("fx-count");
    var category = "all";
    var total = document.querySelectorAll(".fx-cat li").length;
    var buttons = [["all", "All " + total]].concat(sections.map(function (s) { return [s.getAttribute("data-cat"), s.querySelector("h2").firstChild.textContent.trim()]; }));
    buttons.forEach(function (pair) {
      var button = el("button", { type: "button", "aria-pressed": pair[0] === "all" ? "true" : "false", "data-cat": pair[0], text: pair[1] });
      button.addEventListener("click", function () { category = pair[0]; apply(); });
      chips.appendChild(button);
    });
    function apply() {
      var words = norm(input.value).split(" ").filter(Boolean);
      var shown = 0;
      sections.forEach(function (section) {
        var visible = 0;
        [].forEach.call(section.querySelectorAll("li"), function (li) {
          var text = norm(li.getAttribute("data-text"));
          var match = (category === "all" || category === section.getAttribute("data-cat")) && words.every(function (w) { return text.indexOf(w) >= 0; });
          li.hidden = !match;
          if (match) visible++;
        });
        section.hidden = visible === 0;
        shown += visible;
      });
      [].forEach.call(chips.children, function (b) { b.setAttribute("aria-pressed", b.getAttribute("data-cat") === category ? "true" : "false"); });
      count.textContent = shown === total ? "" : shown + " of " + total + " effects";
      if (!shown) count.textContent = "No effect matches. Try a shorter word.";
    }
    input.addEventListener("input", apply);
  }

  function initKeys() {
    var nav = root.navigator || {};
    function pick() {
      var hash = location.hash.slice(1);
      var os = ["mac", "windows", "linux"].indexOf(hash) >= 0 ? hash : computerOs(((nav.userAgentData && nav.userAgentData.platform) || "") + " " + (nav.userAgent || ""));
      var input = document.getElementById("os-" + os);
      if (input) input.checked = true;
    }
    pick();
    root.addEventListener("hashchange", function () { if (["mac", "windows", "linux"].indexOf(location.hash.slice(1)) >= 0) pick(); });
    [].forEach.call(document.querySelectorAll(".os-pick input"), function (input) {
      input.addEventListener("change", function () { history.replaceState(null, "", "#" + input.value); });
    });
  }

  document.documentElement.classList.add("js");
  var page = document.body && document.body.getAttribute("data-page");
  if (page === "download") initDownload();
  else if (page === "effects") initEffects();
  if (document.querySelector(".os-pick")) initKeys();
})(typeof window !== "undefined" ? window : globalThis);
