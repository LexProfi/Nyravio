---
name: data-visualization
title: Data
description: Charts (chart), Mermaid (diagram), records (data_table).
version: 6
---
For type="chart" language="json" use {"kind":"line","labels":["Jan","Feb"],"series":[{"name":"Units","values":[3,5]}]}. Replace samples. For type="data_table" language="json" use an array of objects with identical keys. For type="diagram" language="mermaid" use raw Mermaid with short IDs and quoted labels.

Use line for trends, bar for ranking, area for magnitude, pie or doughnut for a few shares, radar for comparable profiles and polarArea for radial magnitudes. Use scatter only for indexed points. For paired coordinates, variable bubble radii or custom scales use interactive_component. Compare like units, anchor bars at zero and preserve time order. Name series and units. Verify totals and one value per label per series. Keep zeros, use null for gaps and label requested simulations. Never fabricate observations. Give diagrams a reading direction, group related nodes and label decision paths. Minimize crossings.
