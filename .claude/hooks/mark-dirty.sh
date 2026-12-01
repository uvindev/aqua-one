#!/usr/bin/env bash
# PostToolUse on Edit|Write|MultiEdit|NotebookEdit.
# Marks that this session changed files, so the Stop gate knows to run verify.sh.
sid=$(tr -d '\n' | sed -nE 's/.*"session_id"[[:space:]]*:[[:space:]]*"([^"]+)".*/\1/p')
state="${TMPDIR:-/tmp}/claude-verify"
mkdir -p "$state" && touch "$state/${sid:-nosession}.dirty"
exit 0
