#!/usr/bin/env bash
# PreToolUse(Bash): checks before code leaves the machine. Exit 2 blocks the command and tells Claude why.
#  git commit               gitleaks scans the added lines and new files for secrets.
#  git push to main/master  .claude/verify.sh must pass.
#  gh pr merge              the PR's checks must be green.
#  gh pr create, push main  a diff touching auth, payments, migrations, contracts, keys or agent tools
#                           needs an evaluator PASS for HEAD. /evaluate records it.
input=$(cat)
case "$input" in *"git"*"commit"*|*"git"*"push"*|*"gh"*"pr"*) ;; *) exit 0 ;; esac

eval "$(printf '%s' "$input" | python3 -c '
import json, shlex, sys
d = json.load(sys.stdin)
cmd = d.get("tool_input", {}).get("command", "")
try:
    lx = shlex.shlex(cmd, posix=True, punctuation_chars=True)
    lx.whitespace_split = True
    toks = list(lx)
except ValueError:
    toks = cmd.split()
parts, cur = [], []
for t in toks:
    if t in ("&&", "||", ";", "|", "&"):
        parts.append(cur); cur = []
    else:
        cur.append(t)
parts.append(cur)
o = {"commit": 0, "push": 0, "push_main": 0, "pr_create": 0, "merge": 0, "merge_target": "", "merge_repo": ""}
takes_value = {"-t", "--subject", "-b", "--body", "-F", "--body-file", "-A", "--author-email", "--match-head-commit"}
for c in parts:
    while c and "=" in c[0] and not c[0].startswith("-"):
        c = c[1:]
    if len(c) >= 2 and c[0] == "git":
        i = 1
        while i < len(c) and c[i].startswith("-"):
            i += 2 if c[i] in ("-C", "-c") else 1
        sub, rest = (c[i] if i < len(c) else ""), c[i + 1:]
        if sub == "commit":
            o["commit"] = 1
        if sub == "push":
            o["push"] = 1
            refs = [a for a in rest if not a.startswith("-")]
            dests = [r.lstrip("+").split(":")[-1].removeprefix("refs/heads/") for r in refs[1:]]
            if any(x in ("main", "master") for x in dests):
                o["push_main"] = 1
            elif not dests or "HEAD" in dests:
                o["push_main"] = max(o["push_main"], 2)  # depends on the current branch
    if len(c) >= 3 and c[0] == "gh" and c[1] == "pr":
        if c[2] == "create":
            o["pr_create"] = 1
        if c[2] == "merge":
            o["merge"] = 1
            skip = False
            for j, a in enumerate(c[3:], start=3):
                if skip:
                    skip = False
                elif a in ("-R", "--repo"):
                    o["merge_repo"] = c[j + 1] if j + 1 < len(c) else ""; skip = True
                elif a.startswith("--repo="):
                    o["merge_repo"] = a.split("=", 1)[1]
                elif a in takes_value:
                    skip = True
                elif not a.startswith("-") and not o["merge_target"]:
                    o["merge_target"] = a
print("cwd=" + shlex.quote(d.get("cwd") or ""))
for k, v in o.items():
    print(f"{k}={shlex.quote(str(v))}")
')" || exit 0

root=$(git -C "${cwd:-$PWD}" rev-parse --show-toplevel 2>/dev/null) || exit 0
# The global copy defers to a repo-shipped copy so each check runs once.
here="$(cd "$(dirname "$0")" && pwd)"
if [ "$here" != "$root/.claude/hooks" ] && [ -f "$root/.claude/hooks/ship-gate.sh" ]; then exit 0; fi
cd "$root" || exit 0

block() {
  printf 'Blocked by ship-gate: %s\n' "$1" >&2
  [ -n "${2:-}" ] && printf '%s\n' "$2" | tail -n 40 >&2
  exit 2
}

branch=$(git rev-parse --abbrev-ref HEAD 2>/dev/null)
[ "$push_main" = 2 ] && { [ "$branch" = main ] || [ "$branch" = master ]; } && push_main=1
[ "$push_main" = 2 ] && push_main=0

# 1. Secrets in what is about to be committed (added lines and new files, not removals).
if [ "$commit" = 1 ] && command -v gitleaks >/dev/null 2>&1; then
  if ! out=$( { git diff HEAD --no-color -U0 2>/dev/null || git diff --cached --no-color -U0; } | grep -E '^\+' | grep -vE '^\+\+\+ ' |
    cat - <(git ls-files -z -o --exclude-standard | xargs -0 cat 2>/dev/null) | gitleaks stdin --redact --no-banner 2>&1); then
    block "gitleaks found a secret in the changes about to be committed. Remove it, keep it in .env or the platform's secret store, and tell Uvin to rotate it." "$out"
  fi
fi

# 2. Main only moves when verify.sh passes.
if [ "$push_main" = 1 ] && [ -f .claude/verify.sh ]; then
  out=$(bash .claude/verify.sh 2>&1) || block "verify.sh fails, so this can't go to main. Fix the cause, or push a branch and open a PR." "$out"
fi

# 3. A PR merges only when its checks are green.
if [ "$merge" = 1 ] && command -v gh >/dev/null 2>&1; then
  args=(); [ -n "$merge_target" ] && args+=("$merge_target"); [ -n "$merge_repo" ] && args+=(-R "$merge_repo")
  out=$(gh pr checks "${args[@]}" 2>&1); rc=$?
  [ "$rc" = 0 ] || block "this PR's checks aren't all green (gh pr checks exit $rc: 1 failed, 8 pending). Wait or fix; never merge red." "$out"
fi

# 4. High-risk changes need the evaluator's PASS on this exact commit.
if [ "$pr_create" = 1 ] || [ "$push_main" = 1 ]; then
  base=$(git rev-parse --abbrev-ref origin/HEAD 2>/dev/null)
  [ -n "$base" ] && [ "$base" != origin/HEAD ] || base=""
  for b in origin/main origin/master; do [ -z "$base" ] && git rev-parse -q --verify "$b" >/dev/null && base=$b; done
  if [ -n "$base" ] && mb=$(git merge-base "$base" HEAD 2>/dev/null); then
    risky=$(git diff --name-only "$mb" HEAD | grep -iE '(^|/)(auth|authentication|login|sessions?|payments?|billing|checkout|subscriptions?|webhooks?|migrations?|contracts?|wallets?|keys?|secrets?|mcp|agents?/tools)(/|\.|_|-|$)|middleware\.(ts|js)$|schema\.prisma$|\.sql$|\.sol$|stripe|paypal|(^|/)supabase/functions/')
    if [ -n "$risky" ] && [ "$(cat "$(git rev-parse --git-path claude-evaluated)" 2>/dev/null)" != "$(git rev-parse HEAD)" ]; then
      block "this change touches high-risk files and HEAD has no evaluator PASS. Run /evaluate, fix what it finds, then retry." "$risky"
    fi
  fi
fi
exit 0
