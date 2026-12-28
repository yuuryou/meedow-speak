# Build delivery

For every new build delivered to the owner, update this GitHub repository as part of the same task.

- Commit the exact source used for the build. Preserve unrelated local work and remote changes.
- Run the applicable tests and verify the APK signature. State any hardware checks that remain unverified.
- Give each delivered build set a unique tag, such as `v0.2.8`. Keep earlier tags intact.
- Add the build to README.md and save file names and SHA-256 checksums in `builds/<tag>.sha256`. Use separate tags when the source differs.
- Push the source, build record and tag to the authorized remote. Verify the branch and tag against GitHub before reporting success. Follow branch protections where applicable.
- Use GitHub Releases for APKs and optional test kits. Label debug builds as prereleases. If uploads are unavailable, publish source notes and checksums, provide the build files separately and report the upload failure.
- Keep model caches, APK binaries, private signing material, local recordings and transcripts out of Git history.

Local test runs and intermediate compiler outputs do not need a release.

## Unified releases from 0.2.8

Deliver one signed arm64 APK per version (`applicationId: app.meedow.speak`) with normal and whispered speech together. Update `main`, the source tag, `README.md`, checksums and GitHub Release on each delivery. Keep older tags and release assets intact.

The Unified Turbo workflow produces a private unsigned intermediate. Match its SHA-256 to the build log. Sign with `scripts/sign-release`, either in GitHub Actions via encrypted repository secrets (`MEEDOW_KEYSTORE_B64` and `MEEDOW_KEYSTORE_PASSWORD` in `turbo.yml` / `release.yml`, invoking `scripts/sign-release`) or offline (using `MEEDOW_KEYSTORE` and `MEEDOW_KEYSTORE_PASSWORD_FILE` outside Git). Retain the `0.2.8` certificate (`ed5155bd1613357706a0dca72715153e60d3e0cd1e9ab87fcfd7e590eb8e2c13`) for updates. Do not silently substitute a new certificate or debug signature if the release key is unavailable. Confirm the signed APK is non-debuggable and matches the published checksum. Never publish the unsigned intermediate.
