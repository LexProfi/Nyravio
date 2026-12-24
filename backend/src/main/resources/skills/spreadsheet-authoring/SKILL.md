---
name: spreadsheet-authoring
title: Spreadsheets
description: Editable grid (spreadsheet).
version: 4
---
For type="spreadsheet" language="json" return a rectangular array of arrays with unique headers including units, then one record per row. Keep padded IDs as strings. Use numbers for quantities and computed values. No executable formulas.

Put key fields first and label inputs separately from results. Keep dates, precision and categories consistent. Check duplicates, gaps, date ranges and rounding. Recompute any totals and percentages from the rows. Include samples only on request. For CSV export avoid decorative rows, styling, merges and multiple sheets.
