---
name: code-authoring
title: Source files
description: Complete source file (code), beyond a chat snippet.
version: 9
---
For type="code" set language to the source language. Include required imports and entry point where applicable.

Match the surrounding architecture, runtime and dependency versions. Prefer the simplest complete solution. Preserve public contracts and user changes. Keep state ownership clear and validate inputs at trust boundaries. Handle cancellation, errors, cleanup and concurrent updates where relevant. Consider memory, latency and cost at realistic sizes. Avoid new dependencies for small tasks. Check representative inputs, empty and boundary cases, failure paths and compatibility. Separate tests actually run from suggested verification. Put invocation notes outside the file unless the requested format excludes them.
