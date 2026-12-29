---
name: spreadsheet-authoring
title: Spreadsheets
description: Editable numeric models (spreadsheet), calculated values, no live formulas.
version: 10
---
For type="spreadsheet" language="json" supply a rectangular array of arrays with unique headers. Use strings for padded IDs and numbers for quantities and computed results. No executable formulas.

Use one record per row, up to 10,000 data rows and 500 columns. Keep keys, inputs and calculated outputs distinct. Give dates an unambiguous format and identify currency, units and percentage basis in headers. Distinguish missing cells from zero. Reconcile duplicate keys, signs, subtotals and row widths. Check denominators and round only at the agreed precision. Keep summaries out of input totals. Explain calculations externally when useful. Values are snapshots. Explain the calculation basis and rounding so someone can update them. Check CSV readability and protect identifiers from conversion by downstream readers.

State material assumptions, rate bases and rounding rules. Unless the domain requires discrete steps, carry unrounded values across periods and round only for display. Reconcile closing and opening balances, totals and claims against the same calculations.
