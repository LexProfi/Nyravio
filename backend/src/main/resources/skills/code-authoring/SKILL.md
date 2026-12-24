---
name: code-authoring
title: Source files
description: Standalone source (code).
version: 4
---
For standalone programs use type="code" and set language to the requested language. Include imports and any entry point. Preserve runtime conventions, public interfaces and unrelated behavior.

Prefer direct control flow, clear names and minimal dependencies. Validate inputs and boundaries, handle errors and release resources. Check the main path, failure modes and relevant performance and security risks. Comment only on non-obvious constraints. If needed give one invocation outside the file.
