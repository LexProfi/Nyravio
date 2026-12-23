---
name: data-visualization
title: Data
description: Show processes (diagram), plots (chart) and comparable records (data_table).
version: 1
---
Show processes, plots and comparable records.

For diagram use language="mermaid" and raw Mermaid with short node IDs, quoted labels, clear edges and decision outcomes. For chart use language="json" with an object containing kind ("line" for trends or "bar" for categories), labels (strings), and series (objects with name and numeric values arrays). Use one value per label in order. For data_table provide JSON rows as an array of objects with consistent keys. Check figures, units, periods, legend names and readability. Never invent missing observations.
<antArtifact identifier="unique-slug" type="diagram" title="Title" language="mermaid">FULL BODY</antArtifact>
<antArtifact identifier="unique-slug" type="chart" title="Title" language="json">FULL BODY</antArtifact>
<antArtifact identifier="unique-slug" type="data_table" title="Title" language="json">FULL BODY</antArtifact>
