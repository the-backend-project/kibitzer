#!/bin/sh
# Configures a stack of the deployment to Azure (modules/tools/deploy), creating it if it doesn't exist: the region, and
# the keys of kibitzer, encrypted by the stack's secrets provider. A setting the stack has already is kept, so running
# it again only adds what is missing. See "Deploying to Azure" in the README.
#
#   bin/configure-azure.sh <stack> [region]
#
# The region defaults to swedencentral, which has both Flex Consumption and Container Apps. A new stack's secrets are
# encrypted by the secrets provider in PULUMI_SECRETS_PROVIDER, if set, such as the key in Key Vault that
# bin/bootstrap-github.sh of deploy-azure makes for the workflow deploy.yml, and otherwise by Pulumi's default.
#
# The registry of the packages of the releases, with its host, registry, is set from REGISTRY if the stack has none, or
# else to ghcr.io/the-backend-project, so that the program finds the images of a release on any machine.
#
# The API of the language model, llmApi, is set from LLM_API if the stack has none, such as anthropic, and its API key,
# if the stack's llmApi is set, is read from LLM_API_KEY, or else asked for. The token of a Lichess account, which the
# games of Lichess are searched by their first moves with, lichessToken, is set from LICHESS_TOKEN, if given and the
# stack has none. The
# deployment needs curl besides, which calls the function apps provisioning the database and running the migrate admin
# process, so this checks that it is there.
set -e
cd "$(dirname "$0")/.."
[ -n "$1" ] || { echo "Usage: bin/configure-azure.sh <stack> [region]" >&2; exit 2; }
stack=$1
region=${2:-swedencentral}
command -v curl > /dev/null || { echo "The deployment needs curl, which calls the provisioning and migrate function apps" >&2; exit 1; }

pulumi() {
  command pulumi --cwd modules/tools/deploy --stack "$stack" "$@"
}

# Whether the stack has the setting
has() {
  pulumi config get "$1" > /dev/null 2>&1
}

# Sets the secret on standard input, which keeps it out of the arguments of the process
secret() {
  pulumi config set --secret "$1" > /dev/null
  echo "Set $1"
}

command pulumi --cwd modules/tools/deploy stack select --create \
  ${PULUMI_SECRETS_PROVIDER:+--secrets-provider "$PULUMI_SECRETS_PROVIDER"} "$stack"

has azure-native:location || pulumi config set azure-native:location "$region"
has registry || pulumi config set registry "${REGISTRY:-ghcr.io/the-backend-project}"

# The key of the engine service, which the API sends with every game, and the key the users' API keys are sealed with
has engineKey || openssl rand -hex 32 | tr -d '\n' | secret engineKey
has credentialsKey || openssl rand -base64 32 | tr -d '\n' | secret credentialsKey

[ -z "$LLM_API" ] || has llmApi || pulumi config set llmApi "$LLM_API"
if [ -n "$(pulumi config get llmApi 2> /dev/null)" ] && ! has llmApiKey; then
  if [ -z "$LLM_API_KEY" ]; then
    printf 'The API key of the language model (%s): ' "$(pulumi config get llmApi)" >&2
    stty -echo 2> /dev/null || true
    read -r LLM_API_KEY
    stty echo 2> /dev/null || true
    echo >&2
  fi
  [ -n "$LLM_API_KEY" ] || { echo "No API key given for the language model" >&2; exit 1; }
  printf '%s' "$LLM_API_KEY" | secret llmApiKey
fi

[ -z "$LICHESS_TOKEN" ] || has lichessToken || printf '%s' "$LICHESS_TOKEN" | secret lichessToken

echo "Stack $stack is configured."
echo "Deploy the latest release with the workflow deploy.yml, or with:"
echo "  pulumi --cwd modules/tools/deploy --stack $stack up"
echo "Set release to deploy another release, or apiImage and engineImage to deploy images that aren't of a release."
