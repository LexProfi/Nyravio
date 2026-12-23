---
name: spreadsheet-authoring
title: Spreadsheets
description: Build an editable grid (spreadsheet).
version: 1
---
Build an editable grid.

Use language="json". Return a rectangular array of arrays. Give columns distinct names in the first row and include units where useful. Use one record per row and numbers for numeric cells. Provide calculated values, verify totals independently and explain assumptions briefly outside the grid. Do not rely on formula execution, merged cells or multiple sheets. Keep columns suitable for editing and CSV export.
<antArtifact identifier="unique-slug" type="spreadsheet" title="Title" language="json">FULL BODY</antArtifact>
