---
name: data-visualization
title: Data
description: Charts (chart), Mermaid (diagram), records (data_table).
version: 2
---
For type="chart" language="json" use {"kind":"line","labels":["Jan","Feb"],"series":[{"name":"Units","values":[3,5]}]}. Replace sample data. For type="data_table" language="json" use a JSON array of objects with identical keys. For type="diagram" language="mermaid" use raw Mermaid with short IDs and quoted labels.

Start from the question. Use line for trends, area for magnitude, bar for comparisons, pie or doughnut for a few shares, radar for comparable profiles and polarArea for radial magnitudes. Use scatter for indexed points. For bubble charts requiring explicit radii use an interactive_component. Prefer a table for lookup or an interactive_component for custom interactions. Highlight one comparison by ordering and contrast. Avoid misleading scales. Verify units, periods, totals and one value per label per series. Use null for missing observations, never invented zeros. Give diagrams one direction, meaningful groups and labeled branches. Minimize crossings.
