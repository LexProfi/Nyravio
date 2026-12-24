---
name: data-visualization
title: Data
description: Charts (chart), Mermaid (diagram), records (data_table).
version: 4
---
For type="chart" language="json" use {"kind":"line","labels":["Jan","Feb"],"series":[{"name":"Units","values":[3,5]}]}. Replace sample data. For comparable records use type="data_table" language="json" with an array of objects with identical keys, never Markdown. For type="diagram" language="mermaid" use raw Mermaid with short IDs and quoted labels.

Choose the simplest view that answers the question. Use line for trends, area for magnitude, bar for comparisons, pie or doughnut for a few shares, radar for comparable profiles and polarArea for radial magnitudes. Use scatter only for indexed points. For paired coordinates, variable bubble radii or custom interaction use interactive_component. Highlight one comparison by ordering and contrast. Avoid misleading scales. Verify units, periods, totals and one value per label per series. Preserve observed zeros and use null for gaps. Never invent observations. Give diagrams one direction, meaningful groups and labeled branches. Minimize crossings.
