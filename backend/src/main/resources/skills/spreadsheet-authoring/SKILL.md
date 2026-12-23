---
name: spreadsheet-authoring
title: Spreadsheets
description: Editable grid (spreadsheet).
version: 3
---
For type="spreadsheet" language="json" return a rectangular array of arrays with unique headers including units, then one record per row. Keep padded IDs as strings. Put numeric totals in the same column. Never output formulas.

Put key fields first and label inputs separately from results. Keep dates, precision and categories consistent. Check duplicates, gaps, totals, percentages and rounding. Include samples only on request. For CSV export avoid decorative rows, styling, merges and multiple sheets.
