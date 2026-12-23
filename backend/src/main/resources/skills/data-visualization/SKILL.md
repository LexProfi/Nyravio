---
name: data-visualization
title: Data
description: Charts (chart), Mermaid (diagram), records (data_table).
version: 3
---
For type="chart" language="json" use {"kind":"line","labels":["Jan","Feb"],"series":[{"name":"Units","values":[3,5]}]}. Replace sample data. For sorting use type="data_table" language="json" with an array of objects with identical keys, never Markdown. For type="diagram" language="mermaid" use raw Mermaid with short IDs and quoted labels.

Use line for trends, area for magnitude, bar for comparisons, pie or doughnut for a few shares, radar for comparable profiles and polarArea for radial magnitudes. Use scatter for indexed points. Use interactive_component for variable bubble radii or custom interactions. Highlight one comparison by ordering and contrast. Avoid misleading scales. Verify units, periods, totals and one value per label per series. Use null for missing values, never zero. Give diagrams one direction, meaningful groups and labeled branches. Minimize crossings.
