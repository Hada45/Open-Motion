function run(input, am) {
  if (!am.ai.ready("lsdir")) {
    am.status("Downloading the AI model");
    am.ai.download("lsdir");
  }
  am.status("Boosting the picture");
  return am.ai.upscale("lsdir", input.picture, {scale: input.size === 1 ? 4 : 2});
}
