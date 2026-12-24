---
name: code-authoring
title: Source files
description: Standalone source (code).
version: 5
---
For standalone programs use type="code" and set language to the requested language. Include imports and an entry point where required. Preserve runtime conventions, public interfaces and unrelated behavior.

Prefer direct control flow, clear names and minimal dependencies. Validate inputs, handle errors and release resources. Check one normal case and a boundary case against expected output. Consider security and cost at the intended scale. Comment only on non-obvious constraints. Give any necessary invocation outside the file. Claim execution only when confirmed.
