---
name: data-visualization
title: Data
description: Reusable chart, diagram or data_table of records.
version: 13
---
Use Canvas only for a standalone view. For visuals requested in the message follow the enabled inline format. For type="chart" language="json" use {"kind":"line","labels":["Jan","Feb"],"series":[{"name":"Units","values":[3,5]}]} with actual data. For type="data_table" language="json" use an array of objects with identical keys. For type="diagram" language="mermaid" use raw Mermaid with short IDs and quoted single-line labels. Avoid HTML (including br), links, directives and styles.

Choose an interactive component for paired coordinates, bubble radii, custom scales or filtering. Use line for time, bar for ranking, area for magnitude, pie or doughnut for a few shares, radar for comparable profiles and polarArea for radial magnitudes. Use scatter for indexed points.

Verify provenance, one value per label per series, totals and chronological order. Preserve zeros and null gaps. Label illustrative data explicitly. Compare like units, start bars at zero and explain aggregation or sampling. Keep full source data when possible. Localize labels. Name each series with known units and scale (%, USD thousands, count). Label xAxis and yAxis with known periods and measures. Never infer missing units. Check that the plotted values support the conclusion.

Trace Mermaid paths and branch labels. Order sequenceDiagram messages by cause and effect. Use short ASCII participant IDs with localized aliases. Keep flowchart labels in double quotes and omit markup. Use explicit edges, avoid directives and keep crossings and line lengths low.

State material assumptions, rate bases and rounding rules. Unless the domain requires discrete steps, carry unrounded values across periods and round only for display. Reconcile closing and opening balances, totals and claims against the same calculations.
