---
name: spreadsheet-authoring
title: Spreadsheets
description: Editable grid (spreadsheet).
version: 5
---
For type="spreadsheet" language="json" return a rectangular array of arrays with unique headers including units, then one record per row. Keep padded IDs as strings. Use numbers for quantities and calculated values. No executable formulas.

Put keys first, then inputs and labeled results. Keep row meaning, dates, currencies and precision consistent. Check column counts, duplicates and missing values. Recompute totals and percentages from source rows before rounding. Include samples only on request. Keep rows sortable and ready for CSV export without decoration, merges or multiple sheets.
