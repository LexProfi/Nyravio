---
name: frontend-design
title: Interfaces
description: Pages (document) and apps (interactive_component).
version: 7
---
Use type="document" for static pages or type="interactive_component" for apps, language="html". Supply raw <!doctype html> through </html> with inline CSS and app JS. No imports, network, storage or parent access. Fit narrow widths and wire every control.

Build the first view around the primary action or reading path. Use subject-specific imagery and inline SVG icons. Align related content, group by proximity and leave space around focal elements. Set spacing and semantic colors with CSS variables. Choose legible system fonts and tabular figures for comparisons.

Provide named controls, keyboard access and visible focus. Convey selection and errors beyond color. Show how to recover from invalid input. Respect reduced motion. Derive totals and views from one state. Check rounding, reset, zero and boundary values. Wrap long labels, let grid children shrink and check contrast and clipping on resize.
