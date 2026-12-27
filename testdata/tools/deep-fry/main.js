const PLAIN = ["camera", "light", "null", "audio"];

function run(input, am) {
  const k = input.strength / 100;
  const layers = am.project.layers({groups: true});
  const opened = new Set(layers.filter((l) => l.id.includes("/")).map((l) => l.id.slice(0, l.id.lastIndexOf("/"))));
  const locked = [];
  let pictures = 0;
  let sounds = 0;
  layers.forEach((layer) => {
    if (locked.some((id) => layer.id.startsWith(id + "/"))) return;
    if (layer.locked) {
      locked.push(layer.id);
      return;
    }
    if (opened.has(layer.id)) return;
    if (PLAIN.indexOf(layer.kind) < 0) {
      fry(am, layer.id, k);
      pictures++;
    }
    if (layer.kind === "audio" || layer.kind === "video") {
      crunch(am, layer, k);
      sounds++;
    }
  });
  if (pictures + sounds === 0) throw new Error("There is nothing to deep fry yet");
  return "Deep fried " + pictures + " layers and " + sounds + " sounds. Undo takes it all back.";
}

function fry(am, id, k) {
  am.project.addEffect(id, "sharpen", {sharpness: 1 + 5 * k, radius: 1 + k});
  am.project.addEffect(id, "temperature", {kelvin: 3600, strength: 0.6 * k});
  am.project.addEffect(id, "saturationvibrance", {saturation: k, vibrance: 1 + k});
  am.project.addEffect(id, "brightnesscontrast", {brightness: 0.05 + 0.1 * k, contrast: 0.3 + 1.3 * k});
  am.project.addEffect(id, "posterize", {levels: Math.round(22 - 17 * k)});
  am.project.addEffect(id, "noise", {amount: 0.03 + 0.12 * k});
}

function crunch(am, layer, k) {
  am.project.addSoundEffect(layer.id, "bassboost", {amount: 4 + 12 * k});
  am.project.addSoundEffect(layer.id, "distortion", {drive: 10 + 34 * k, tone: 12000 - 6000 * k});
  if (layer.volume > 0) am.project.setVolume(layer.id, layer.volume * (1 + 0.5 * k));
}
