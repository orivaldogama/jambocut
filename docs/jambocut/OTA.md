# JamboCut OTA updates

The app checks the fork's own GitHub releases
(`orivaldogama/jambocut`, never upstream) in Settings → Atualizações.
Nothing downloads or installs without the user tapping, and Android
shows its own install confirmation.

## Release contract

- Tag: `v<upstream-version>-agent.<n>`, e.g. `v0.2.15-agent.5`.
- Asset: `JamboCut-<tag>-android-arm64.apk`, signed with the fork key.
- The APK's `versionName` is `<upstream-version>-agent.<n>` and its
  `versionCode` is the upstream base code plus `<n>` (Gradle property
  `jambocutBuild`), so every release installs over the previous one.
- `<n>` is the `jambocut-apk.yml` run number: always growing, never
  reused. Keep it well under 256 between upstream patch bumps; if it
  ever approaches that, bump the scheme here and in `Updater.kt`
  together.

## Workflow changes (apply via the GitHub web UI)

The GitHub integration cannot write `.github/workflows/`, so these two
edits are applied by hand in the browser. Until they land, the app side
is inert: it finds no release and says it is up to date or cannot check.

### 1. `.github/workflows/mobile.yml`

Add an input under `workflow_call.inputs`, after `sign`:

```yaml
      jambocut_build:
        description: JamboCut fork build number added to the Android versionCode
        type: number
        default: 0
```

And in the "Build the APK" step, pass it to Gradle:

```yaml
            ./gradlew --no-daemon assembleRelease -Pabis=${{ matrix.android_abi }} -PjambocutBuild=${{ inputs.jambocut_build || 0 }} ${{ !matrix.ship && '-Psmoke=true' || '' }}
```

### 2. `.github/workflows/jambocut-apk.yml` (replace whole file)

```yaml
name: JamboCut APK

on:
  workflow_dispatch:

permissions:
  contents: write

jobs:
  phones:
    uses: ./.github/workflows/mobile.yml
    with:
      sign: true
      jambocut_build: ${{ github.run_number }}
    secrets: inherit

  publish:
    name: Publish OTA release
    needs: phones
    runs-on: ubuntu-24.04
    steps:
      - uses: actions/checkout@v4
      - uses: actions/download-artifact@v4
        with:
          name: Concat-android-arm64
          path: apk
      - name: Create the release
        env:
          GH_TOKEN: ${{ github.token }}
        run: |
          set -euo pipefail
          version=$(sed -n 's/^version = "\(.*\)"/\1/p' src/Cargo.toml | head -1)
          tag="v$version-agent.$GITHUB_RUN_NUMBER"
          asset="JamboCut-$tag-android-arm64.apk"
          cp apk/Concat-*-android-arm64.apk "$asset"
          gh release create "$tag" "$asset" \
            --title "JamboCut $version (build $GITHUB_RUN_NUMBER)" \
            --notes "Atualização do JamboCut. Instale por cima da versão atual; seus projetos ficam."
```

After both edits, run **JamboCut APK** once: that publishes the first
OTA release. Phones with an older build then see it in
Settings → Atualizações.
