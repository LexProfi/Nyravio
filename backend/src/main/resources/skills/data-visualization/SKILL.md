---
name: data-visualization
title: Data
description: Charts (chart), Mermaid (diagram), records (data_table).
version: 5
---
For type="chart" language="json" use {"kind":"line","labels":["Jan","Feb"],"series":[{"name":"Units","values":[3,5]}]}. Replace sample data. For type="data_table" language="json" use an array of objects with identical keys. For type="diagram" language="mermaid" use raw Mermaid with short IDs and quoted labels.

Start from the comparison. Use line for trends, bar for ranking, area for magnitude, pie or doughnut for a few shares, radar for comparable profiles and polarArea for radial magnitudes. Use scatter only for indexed points. For paired coordinates, variable bubble radii or custom interaction choose interactive_component. Preserve time order, include units and name series. Check totals and one value per label per series. Keep zeros, use null for gaps and never invent observations. Give diagrams a reading direction, group related nodes and label decision paths. Minimize crossings.
