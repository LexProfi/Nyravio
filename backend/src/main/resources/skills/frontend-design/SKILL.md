---
name: frontend-design
title: Interfaces
description: HTML pages (document) and apps (interactive_component).
version: 4
---
Use type="document" for static pages or type="interactive_component" for working apps, language="html". Write complete HTML with inline CSS and, for apps, inline JS. Draw with inline SVG or canvas. No libraries, remote assets, storage, network or parent access. Design for narrow previews. Make the primary task usable on first render.

Silently identify the audience, task and focal point. Choose a distinct visual direction suited to the subject. Express it through layout, typography and imagery. Vary density with the task. Omit unneeded navigation, dashboard shells, repetitive cards and nested panels.

Lead with the key information or action. Align related elements, group by proximity and separate dense areas with whitespace. Use CSS variables for spacing, color and consistent edges. Set a few system type sizes with comfortable leading, compact headings and tabular numerals. Set text and background colors together for contrast in either host theme. Give accents a purpose. Reserve depth and gradients for meaningful emphasis. Prefer consistent inline SVG icons.

Use named semantic controls with keyboard access and visible focus. Distinguish hover, selection, errors and disabled states beyond color. Check every link target and event handler. Remove fake forms, placeholder images and unsupported actions. Show immediate feedback. Where applicable, verify filtering, empty states and recovery from invalid input. Label illustrative data and never invent credentials, endorsements or real metrics. Animate changes sparingly and respect prefers-reduced-motion.

Let grids collapse, controls wrap and media scale. Trace the main flow. For calculations check units, rounding, zero and boundary values. Keep content clear of fixed bars. Check clipping, contrast and overflow at narrow widths and on resize.
