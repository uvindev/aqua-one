#!/usr/bin/env bash
# Stop hook. If this session edited files and the repo defines .claude/verify.sh, run it.
# Exit 2 hands the failure back to Claude, which keeps working until the check passes.
# After 5 failed rounds the gate releases and tells Uvin, so a stuck loop never spins forever.
MAX=5
input=$(cat)
dir="${CLAUDE_PROJECT_DIR:-$PWD}"
[ -f "$dir/.claude/verify.sh" ] || exit 0

# The global copy defers to a repo-shipped copy so the gate runs once per stop.
here="$(cd "$(dirname "$0")" && pwd)"
if [ "$here" != "$dir/.claude/hooks" ] && [ -f "$dir/.claude/hooks/verify-gate.sh" ]; then exit 0; fi

sid=$(printf '%s' "$input" | tr -d '\n' | sed -nE 's/.*"session_id"[[:space:]]*:[[:space:]]*"([^"]+)".*/\1/p')
state="${TMPDIR:-/tmp}/claude-verify"
dirty="$state/${sid:-nosession}.dirty"
tries="$state/${sid:-nosession}.tries"
[ -f "$dirty" ] || exit 0

if out=$(cd "$dir" && bash .claude/verify.sh 2>&1); then
  rm -f "$dirty" "$tries"
  exit 0
fi

n=$(( $(cat "$tries" 2>/dev/null || echo 0) + 1 ))
if [ "$n" -gt "$MAX" ]; then
  rm -f "$dirty" "$tries"
  printf '{"systemMessage": "verify.sh still failing after %s fix rounds. Gate released; this needs Uvin."}\n' "$MAX"
  exit 0
fi
echo "$n" > "$tries"
{
  echo "Stop blocked: .claude/verify.sh failed (round $n of $MAX). Fix the cause, then finish. Do not weaken, skip or delete the check."
  echo "If finishing needs a decision only Uvin can make, say so in one line."
  printf '%s\n' "$out" | tail -n 80
} >&2
exit 2
