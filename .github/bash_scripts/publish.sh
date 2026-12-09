#!/usr/bin/env bash
# Publish the library artifact from gradle.properties to AWS CodeArtifact.
#
# All AWS/CodeArtifact settings are supplied via environment variables so no
# internal account IDs, repository names, or credentials are stored in git.
#
# Required env vars:
#   CODEARTIFACT_DOMAIN        CodeArtifact domain name
#   CODEARTIFACT_DOMAIN_OWNER  12-digit AWS account ID owning the domain
#   CODEARTIFACT_REPOSITORY    CodeArtifact Maven repository name
#   AWS_REGION                 AWS region of the domain
#
# Optional env vars:
#   AWS_PROFILE                AWS CLI / SSO profile to use
#
# PGP signing properties (pgpSigningKeyId, pgpSigningPassword, pgpSigningKey)
# are read by Gradle from ~/.gradle/gradle.properties (never stored in the repo).
set -euo pipefail

: "${CODEARTIFACT_DOMAIN:?CODEARTIFACT_DOMAIN is required}"
: "${CODEARTIFACT_DOMAIN_OWNER:?CODEARTIFACT_DOMAIN_OWNER is required}"
: "${CODEARTIFACT_REPOSITORY:?CODEARTIFACT_REPOSITORY is required}"
: "${AWS_REGION:?AWS_REGION is required}"

if ! command -v aws >/dev/null 2>&1; then
    echo "aws CLI is required" >&2
    exit 1
fi

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$repo_root"

group_id=$(grep -E '^GROUP=' gradle.properties | cut -d= -f2- | tr -d '[:space:]')
artifact_id=$(grep -E '^POM_ARTIFACT_ID=' gradle.properties | cut -d= -f2- | tr -d '[:space:]')
version_name=$(grep -E '^VERSION_NAME=' gradle.properties | cut -d= -f2- | tr -d '[:space:]')

if [ -z "$group_id" ] || [ -z "$artifact_id" ] || [ -z "$version_name" ]; then
    echo "GROUP, POM_ARTIFACT_ID, and VERSION_NAME must be set in gradle.properties" >&2
    exit 1
fi

if ! aws sts get-caller-identity >/dev/null 2>&1; then
    echo "AWS credentials are missing or expired. Run 'aws sso login' first." >&2
    exit 1
fi

if aws codeartifact describe-package-version \
    --domain "$CODEARTIFACT_DOMAIN" \
    --domain-owner "$CODEARTIFACT_DOMAIN_OWNER" \
    --repository "$CODEARTIFACT_REPOSITORY" \
    --format maven \
    --namespace "$group_id" \
    --package "$artifact_id" \
    --package-version "$version_name" \
    --region "$AWS_REGION" >/dev/null 2>&1; then
    echo "${group_id}:${artifact_id}:${version_name} already exists in CodeArtifact; skipping publish."
    exit 0
fi

repo_url=$(aws codeartifact get-repository-endpoint \
    --domain "$CODEARTIFACT_DOMAIN" \
    --domain-owner "$CODEARTIFACT_DOMAIN_OWNER" \
    --repository "$CODEARTIFACT_REPOSITORY" \
    --format maven \
    --region "$AWS_REGION" \
    --query repositoryEndpoint \
    --output text)

# Short-lived (15 min) token scoped only to the Gradle child process.
auth_token=$(aws codeartifact get-authorization-token \
    --domain "$CODEARTIFACT_DOMAIN" \
    --domain-owner "$CODEARTIFACT_DOMAIN_OWNER" \
    --region "$AWS_REGION" \
    --duration-seconds 900 \
    --query authorizationToken \
    --output text)

if [ -z "$repo_url" ] || [ -z "$auth_token" ]; then
    echo "Failed to resolve CodeArtifact endpoint or authorization token" >&2
    exit 1
fi

echo "Publishing ${group_id}:${artifact_id}:${version_name}..."
CODEARTIFACT_REPO_URL="$repo_url" \
CODEARTIFACT_AUTH_TOKEN="$auth_token" \
    ./gradlew --no-daemon :app:publish
