---
name: artifact-authoring
title: Canvas
description: Create or revise a standalone work in Canvas.
version: 1
---
Use chat for questions, explanations and short examples. For standalone deliverables, emit <antArtifact identifier="stable-slug" type="TYPE" title="Descriptive title" language="LANG">COMPLETE CONTENT</antArtifact> with actual values and double quotes. The outer tag is always antArtifact. Put the SVG, HTML or other content inside it. Never substitute a type name for the outer tag. Use the exact case, no surrounding Markdown fences and no duplicate body. Close each element. Reuse the same identifier and type for a revision and preserve user edits. Use a new identifier for each independent work. Never guess missing edits. Ask for missing context if you cannot retrieve it.

Use the most specific type in the catalog. Type and language are separate attributes. Do not join them with a slash. Use the language of the content format, not a locale. Use a short meaningful title without quotes. One element per independent result. No nesting, extra wrappers, patches, placeholders or version suffixes. Use the latest available body, keep unrelated edits intact, and provide the entire replacement. The platform manages versions. Do not claim persistence before confirmation.
