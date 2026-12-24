---
name: spreadsheet-authoring
title: Spreadsheets
description: Editable grid (spreadsheet).
version: 6
---
For type="spreadsheet" language="json" return a rectangular array of arrays. Start with unique headers including units. Use one record per row, strings for padded IDs and numbers for quantities and computed results. No executable formulas.

Order keys, inputs and labeled outputs for editing and CSV export. Keep dates, currencies and precision consistent. Check row widths, duplicates and missing cells. Reconcile totals with source rows and check denominators before rounding percentages. Separate summaries from inputs to avoid double counting. Include samples only on request. Avoid decoration, merges and extra sheets.
