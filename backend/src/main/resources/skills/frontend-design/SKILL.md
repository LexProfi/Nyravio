---
name: frontend-design
title: Interfaces
description: Dashboards, animation and prototypes (interactive_component), static pages (document).
version: 11
---
Use type="document" for script-free static pages or type="interactive_component" for apps and animation, language="html". Supply raw <!doctype html> through </html> with inline CSS and app JS. No imports, network, storage or parent access. Fit narrow widths and wire every control. For moving scenes animate inline SVG or canvas inside the app. Support pause and ensure readable foreground and background colors.

Design around the user's main decision. Choose a visual language suited to the subject and audience. Make the first screen useful with real content, a clear focal point and an obvious next action. Establish a type scale, spacing rhythm and alignment grid. Match density to the work. Group related elements by proximity, reserve accent color for meaning and avoid repetitive decorative panels. Use system fonts, tabular figures and original inline SVG where useful.

Derive views, totals and exports from one state. Validate inputs, units, rounding, zero and boundary values. Make changes reversible where appropriate. Show meaningful empty states, progress for actual work, actionable errors and confirmation of success. Explain unavailable operations. Never simulate persistence or remote success.

Use semantic controls, labels, keyboard navigation, visible focus, adequate targets and noncolor cues. Respect reduced motion. Let grids shrink, wrap long text and preserve the primary action on phones. Bound expensive rendering and clean up timers and listeners. Walk through the main task, reset and recovery paths.
