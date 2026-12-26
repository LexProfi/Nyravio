---
name: data-visualization
title: Data
description: Charts (chart), Mermaid (diagram), records (data_table).
version: 8
---
For type="chart" language="json" use {"kind":"line","labels":["Jan","Feb"],"series":[{"name":"Units","values":[3,5]}]} with actual data. For type="data_table" language="json" use an array of objects with identical keys. For type="diagram" language="mermaid" use raw Mermaid with short IDs and quoted labels.

Use the same data format for inline charts when supported. Use line for trends, bar for ranking, area for magnitude, pie or doughnut for a few shares, radar for comparable profiles and polarArea for radial magnitudes. Use scatter for indexed points only. Paired coordinates, bubble radii and custom scales need an interactive component. Compare like units, anchor bars at zero and preserve time order. Name series and units. Check totals and one value per label per series. Keep zeros, use null for gaps and label simulations. Give diagrams a reading direction, group related nodes and label branches. Minimize crossings.
