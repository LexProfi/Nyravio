---
name: frontend-design
title: Interfaces
description: HTML pages (document) and apps (interactive_component).
version: 6
---
Use type="document" for static pages or type="interactive_component" for apps, language="html". Write raw <!doctype html> through </html> with inline CSS and app JS. No imports, network, storage or parent access. Fit narrow Canvas widths and wire every control.

Design the first view around what this audience came to see or do. Let the subject determine the grid, type and palette. Give an editorial page a focal image and reading path, a working surface a reachable action and visible result. Draw distinctive subject details and consistent icons with inline SVG. Omit ornamental navigation, filler badges, placeholder metrics and invented endorsements.

Align related content. Group by proximity before adding panels. Leave space around focal elements and pack comparisons closer. Set spacing, edges and semantic colors with CSS variables. Pair expressive system headings with legible body type and tabular figures. Check contrast in each state.

Use named controls, keyboard access and visible focus. Show selection, errors and disabled states beyond color. Explain recovery from invalid or empty input. Animate changes briefly and respect prefers-reduced-motion. Derive totals and views from one state. Trace units, rounding, reset, zero and boundary values. Let grid children shrink, wrap long labels and totals, bound inputs and scale graphics. Check clipping on resize. Prioritize working behavior over decoration.
