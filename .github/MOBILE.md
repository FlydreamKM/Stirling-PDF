# Hybrid Android automation

The fork keeps its Android implementation in the independent, MIT-licensed `mobile/` directory. The upstream application remains under its existing root and per-directory licenses.

## Workflows

- **Mobile CI** runs for pull requests that touch `mobile/**` or the mobile workflows. It checks the license boundary, verifies that the upstream compression/OCR contracts still exist, runs TypeScript and Kotlin tests, and uploads a debug APK.
- **Sync upstream for mobile** runs daily at 03:17 UTC and can also be started manually. It performs a normal merge of `Stirling-Tools/Stirling-PDF#main`. It never force-pushes and never resolves conflicts with `ours` or `theirs`. A conflict opens or updates an issue labelled `upstream-sync-conflict`, then fails the run for manual resolution.
- **Mobile versioned release** runs for mobile changes on `main` and after a successful upstream sync. Every source commit gets an immutable tag containing the upstream application version and commit SHA. Existing tags cause duplicate runs to skip publication, and old releases are never replaced.

A push made by the sync workflow uses GitHub's token, which normally does not start another push workflow. The sync workflow therefore calls the reusable release workflow directly after pushing the merge commit.

## APK signing

Without signing secrets, releases contain an explicitly labelled **debug test APK**. It is suitable for installation testing, not production distribution.

For upgradeable production APKs, the repository owner must configure these Actions secrets manually:

- `ANDROID_KEYSTORE_B64`: base64-encoded JKS/PKCS12 keystore
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_PASSWORD`

The release workflow then builds `app-release-unsigned.apk`, aligns and signs it with Android SDK build tools, verifies the signature, and attaches a SHA-256 checksum. The keystore and passwords are never committed.

## Manual operations

```bash
# Check for and merge a new upstream revision
gh workflow run mobile-sync-upstream.yml

# Rebuild a particular commit; an existing release for that commit is not duplicated
gh workflow run mobile-release.yml -f target_sha=<full-commit-sha>

# Inspect failures and published assets
gh run list --limit 10
gh release list --limit 10
```

Upstream workflows can be disabled in the fork's Actions settings if they are not relevant to the Android fork. This is a repository setting and does not require modifying upstream workflow files.
