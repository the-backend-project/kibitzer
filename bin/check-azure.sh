#!/bin/sh
# Checks that kibitzer deployed to Azure (modules/tools/deploy) answers, as build.yml checks it in Compose: a game posted
# to the API is analysed, and summed up if a model is configured, the engine service, which is public, refuses a game
# without its key, and the API reads the games of a player of chess.com, which is behind Cloudflare and refuses some
# clients, and of Lichess. Run from the repository root, with Pulumi logged in to the backend of the stack. Needs curl and
# jq. The workflow deploy.yml runs it after deploying a release.
#
#   bin/check-azure.sh <stack>
#
# The apps scale to zero and the database pauses, so the first requests start them, which may take minutes. An analysis
# may take up to 240 seconds, after which the API sends it again, and a summary minutes more. Each step is tried again
# for up to 10 minutes.
set -e
cd "$(dirname "$0")/.."
[ -n "$1" ] || { echo "Usage: bin/check-azure.sh <stack>" >&2; exit 2; }
stack=$1
deadline=600

pulumi() {
  command pulumi --cwd modules/tools/deploy --stack "$stack" "$@"
}

# Runs the command until it succeeds, for up to $deadline seconds
retry() {
  start=$(date +%s)
  until "$@"; do
    if [ $(($(date +%s) - start)) -ge "$deadline" ]; then
      echo "Gave up after $deadline seconds" >&2
      return 1
    fi
    sleep 10
  done
}

api=$(pulumi stack output url)
engine=$(pulumi stack output engineUrl)
# The URLs end with a slash
api=${api%/} engine=${engine%/}

echo "Waiting for the API and the engine service"
retry curl -sf --max-time 120 "$api/health" -o /dev/null
retry curl -sf --max-time 120 "$engine/health" -o /dev/null

echo "Posting a game to the engine service without its key"
status=$(printf '1. e4 e5 1-0\n' | curl -s --max-time 120 -o /dev/null -w '%{http_code}' --data-binary @- "$engine/analyses")
[ "$status" = 401 ] || { echo "The engine service answered $status, not 401" >&2; exit 1; }

# Summed up if the API has a model configured, and only analysed otherwise
expected=Analysed
[ "$(curl -sf --max-time 120 "$api/models" | jq -r '.configured != null')" = true ] && expected=Summarised

echo "Posting a game to the API, expecting it $expected"
location=$(printf '1. e4 e5 2. Bc4 Nc6 3. Qh5 Nf6 4. Qxf7# 1-0\n' \
  | curl -sf --max-time 120 --data-binary @- -D - -o /dev/null "$api/games" | tr -d '\r' | sed -n 's/^location: //Ip')
[ -n "$location" ] || { echo "The API didn't take the game" >&2; exit 1; }
game=$(mktemp)
finished() {
  curl -sf --max-time 120 "$api$location" > "$game" || return 1
  status=$(jq -r .status "$game")
  case $status in
    "$expected") return 0 ;;
    Refused) echo "The engine service refused the game" >&2; exit 1 ;;
    *) echo "  $status" >&2; return 1 ;;
  esac
}
retry finished || { cat "$game" >&2; exit 1; }
jq -e '.black.blunders == 1' "$game" > /dev/null || { echo "The analysis misses Black's blunder" >&2; cat "$game" >&2; exit 1; }
[ "$expected" = Analysed ] || jq -e '.summary | length > 0' "$game" > /dev/null \
  || { echo "The game has no summary" >&2; exit 1; }
jq -r '"  \(.engine), \(.moves | length) half-moves"' "$game"
rm -f "$game"

echo "Reading the games of a player of chess.com"
months=$(mktemp)
curl -s --max-time 120 -o "$months" -w '%{http_code}' "$api/chess.com/hikaru/games" | grep -qx 200 \
  || { echo "The API can't read the games of chess.com:" >&2; cat "$months" >&2; exit 1; }
month=$(jq -r '.months[0]' "$months")
curl -sf --max-time 120 "$api/chess.com/hikaru/games/$month" | jq -e '.games | length > 0' > /dev/null \
  || { echo "The API read no games of chess.com of $month" >&2; exit 1; }
echo "  $(jq '.months | length' "$months") months"
rm -f "$months"

echo "Reading the games of a player of Lichess"
games=$(mktemp)
curl -s --max-time 120 -o "$games" -w '%{http_code}' "$api/lichess/DrNykterstein/games" | grep -qx 200 \
  || { echo "The API can't read the games of Lichess:" >&2; cat "$games" >&2; exit 1; }
jq -e '(.games | length) > 0 and (.games[0].pgn | length) > 0' "$games" > /dev/null \
  || { echo "The API read no games of Lichess" >&2; exit 1; }
echo "  $(jq '.games | length' "$games") games"
rm -f "$games"

echo "OK"
