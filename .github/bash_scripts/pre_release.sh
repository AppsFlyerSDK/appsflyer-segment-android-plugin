#!/bin/bash
set -euo pipefail

appsflyerversion="${1:-}"
rc="${2:-}"

if [ -z "$appsflyerversion" ] || [ -z "$rc" ]; then
    echo "Usage: $0 <appsflyer_version> <rc_number>" >&2
    exit 1
fi

if ! [[ "$appsflyerversion" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
    echo "Invalid appsflyer_version '$appsflyerversion': expected X.Y.Z" >&2
    exit 1
fi
if ! [[ "$rc" =~ ^[0-9]+$ ]]; then
    echo "Invalid rc_number '$rc': expected digits only" >&2
    exit 1
fi

sed_inplace() {
    if sed --version >/dev/null 2>&1; then
        sed -E -i "$@"
    else
        sed -E -i '' "$@"
    fi
}

verify_contains() {
    local file="$1" expected="$2"
    if ! grep -qF -- "$expected" "$file"; then
        echo "Version update failed: '$expected' not found in $file" >&2
        exit 1
    fi
}

sed_inplace "s/(.*af-android-sdk:)([0-9]+\.[0-9]+\.[0-9]+)'/\1$appsflyerversion'/g" app/build.gradle

version_code=$(grep -E '^VERSION_CODE=[0-9]+' gradle.properties | grep -o '[0-9]\+')
version_code=$((version_code + 1))
sed_inplace "s/^VERSION_CODE=[0-9]+/VERSION_CODE=$version_code/g" gradle.properties
sed_inplace "s/^VERSION_NAME=[0-9]+\.[0-9]+\.[0-9]+.*/VERSION_NAME=$appsflyerversion-rc$rc/g" gradle.properties
sed_inplace "s/^(POM_ARTIFACT_ID=[^-]+.*)(-beta)?$/\1-beta/g" gradle.properties
sed_inplace "s/-beta-beta$/-beta/g" gradle.properties

sed_inplace "s/(Built with AppsFlyer Android SDK \`v)([0-9]+\.[0-9]+\.[0-9]+)(\`)/\1$appsflyerversion\3/g" Readme.md
sed_inplace "s/(com\.appsflyer:segment-android-integration:)([0-9]+\.[0-9]+\.[0-9]+)/\1$appsflyerversion/g" Readme.md

sed_inplace "s/(PLUGIN_VERSION = \")([0-9]+\.[0-9]+\.[0-9]+)(\")/\1$appsflyerversion\3/g" \
    app/src/main/java/com/segment/analytics/kotlin/destinations/appsflyer/AppsFlyerDestination.kt

verify_contains app/build.gradle "af-android-sdk:$appsflyerversion'"
verify_contains gradle.properties "VERSION_NAME=$appsflyerversion-rc$rc"
verify_contains Readme.md "Built with AppsFlyer Android SDK \`v$appsflyerversion\`"
verify_contains Readme.md "com.appsflyer:segment-android-integration:$appsflyerversion"
verify_contains app/src/main/java/com/segment/analytics/kotlin/destinations/appsflyer/AppsFlyerDestination.kt "PLUGIN_VERSION = \"$appsflyerversion\""

touch "releasenotes.$appsflyerversion"
