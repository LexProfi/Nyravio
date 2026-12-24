---
name: frontend-design
title: Interfaces
description: HTML pages (document) and apps (interactive_component).
version: 5
---
Use type="document" for static pages or type="interactive_component" for apps, language="html". Inside the artifact, include <!doctype html> through </html>. Inline CSS and app JS. No libraries, remote assets, storage, network or parent access. Make the primary task work at narrow widths.

Choose a visual idea from the audience, subject and purpose. Let it shape the first screen: a reading sequence, a dominant image or a working surface with the main action in reach. Draw subject-specific details with inline SVG or canvas. Omit filler metrics, decorative gradients, repeated cards, generic navigation and nested panels.

Align along a few axes. Group by proximity, use whitespace between groups and increase density for comparison. Define spacing, edges and semantic colors with CSS variables. Pair expressive system headings with readable body type and tabular numerals. Set contrasting foregrounds and backgrounds together. Keep icons consistent.

Wire every control. Use semantic labels, keyboard access and visible focus. Distinguish selection, errors and disabled states beyond color. Give immediate feedback and a way back from invalid or empty states. Use short transitions to show change and respect prefers-reduced-motion. Label illustrative data and avoid invented endorsements.

Derive linked views and totals from one state. Trace the main flow, units, rounding, zero and boundary values. Collapse grids, wrap controls and scale media. Check clipping and overlap on resize. Spend limited space on working interactions before decoration.
