#!/bin/bash
set -euo pipefail

releaseversion="${1:-}"

if [ -z "$releaseversion" ]; then
    echo "Usage: $0 <release_version>" >&2
    exit 1
fi

if ! [[ "$releaseversion" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
    echo "Invalid release_version '$releaseversion': expected X.Y.Z" >&2
    exit 1
fi

sed_inplace() {
    if sed --version >/dev/null 2>&1; then
        sed -E -i "$@"
    else
        sed -E -i '' "$@"
    fi
}

rm -f "releasenotes.$releaseversion"

sed_inplace "s/^VERSION_NAME=[0-9]+\.[0-9]+\.[0-9]+.*/VERSION_NAME=$releaseversion/g" gradle.properties
sed_inplace "s/^(POM_ARTIFACT_ID=.*)-beta$/\1/g" gradle.properties

if ! grep -qx -- "VERSION_NAME=$releaseversion" gradle.properties; then
    echo "Release update failed: VERSION_NAME=$releaseversion not found in gradle.properties" >&2
    exit 1
fi
if grep -qE '^POM_ARTIFACT_ID=.*-beta$' gradle.properties; then
    echo "Release update failed: POM_ARTIFACT_ID still ends with -beta" >&2
    exit 1
fi
