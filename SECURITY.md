# Security

Report vulnerabilities privately through the repository's Security tab (*Report a vulnerability*). Please do not open a
public issue. Include the app version, the Android or Windows version, what you did and what happened.

Open Motion is a volunteer open-source project, so there is no guaranteed deadline. Fixes go into the latest release.

Project files and packages can come from anywhere and are treated as untrusted: the importer limits their size and
refuses references to the app's private files.

## Code Signing Policy

Free code signing for Windows builds is provided by [SignPath.io](https://signpath.io/), with a certificate by
[SignPath Foundation](https://signpath.org/).

### Project Roles

- **Committers and Reviewers:** `Hada45` (repository maintainer)
- **Approvers:** `Hada45` (repository maintainer)

### Build & Signing Process

- Signed Windows binaries (`OpenMotion.exe`, `OpenMotionSetup.exe`, `amdesktop.dll`, and `OpenMotion-<version>-windows-x64-setup.exe`) are built strictly from public commits in this repository using GitHub Actions (`.github/workflows/windows.yml`).
- No externally built binaries are submitted for signing.
- Releases follow the privacy practices documented in [PRIVACY.md](PRIVACY.md).
