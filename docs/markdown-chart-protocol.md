# Native Markdown charts (v1)

Use a **closed** Markdown code fence with the case-sensitive info string `eta-chart` (no extra words). Its body is one strict JSON object. The original v1 single-series payload remains supported:

````markdown
```eta-chart
{"version":1,"type":"line","title":"Weekly usage","unit":"kWh","labels":["Mon","Tue","Wed"],"values":[1.2,2.8,2.4]}
```
````

For multiple named series, use the same shared categorical labels and replace `values` with up to eight named `series` entries:

````markdown
```eta-chart
{"version":1,"type":"line","title":"Latency","unit":"ms","labels":["Mon","Tue","Wed"],"series":[{"name":"API","values":[120,145,132]},{"name":"DB","values":[80,91,86]}]}
```
````

- Required: `version` (JSON number token `1`), `type`, `labels`, and exactly one of `values` or `series`. Each series has a nonblank `name` and `values`; names must be unique. Key order is immaterial. Unknown or duplicate keys, comments, trailing commas, quoted numbers, and `null` are rejected.
- `type` is `line` (2–120 labels), `bar` (1–32), or `donut` (1–12). A multi-series chart supports named line and bar series; donut remains single-series. All series must have one value per shared label. Series and category order, and repeated category labels, are preserved. Bars include a zero baseline, with negatives extending to the opposite side.
- Optional `title` and `unit` are nonblank JSON strings; labels, title, and unit are at most 64, 96, and 24 UTF-16 code units. Series names are at most 48 code units. Strings cannot include C0/C1 controls, U+2028–U+202E, U+2066–U+2069, or unpaired surrogates.
- The body limit is 16,384 UTF-16 code units. Each value follows JSON number syntax, at most 32 characters with any explicit exponent within −99…99. A value may be zero or have an absolute magnitude in `[1e-12, 1e12]`. Plots use floating-point coordinates; original numeric tokens are retained in data view and line-chart readout.
- Multi-series line plots share a common Y range and categorical X positions. Long-press and drag on the plot to inspect all series at the selected category; the legend maps series to color. The accessible data view presents the shared label and each series column. Invalid payloads and unclosed fences (including ones temporarily closed by streaming) remain ordinary copyable code blocks.
- Rendering and parsing are local. No HTML, script, image loading, or network fetch is involved.
