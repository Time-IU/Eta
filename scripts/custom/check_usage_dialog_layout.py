#!/usr/bin/env python3
"""No Gradle/Android needed. Source contracts + explicit dp line-box budget.
Not a Compose renderer: font fallback, pixel rounding and device insets need device tests.
"""
from pathlib import Path
import json
import re
import sys

ROOT = Path(__file__).resolve().parents[2]
COMPONENTS = ROOT / 'app/src/main/kotlin/io/github/mangi/eta/ui/components'
u = (COMPONENTS / 'UnifiedUsageSheet.kt').read_text()
r = (COMPONENTS / 'CompactMetricRow.kt').read_text()
w = (COMPONENTS / 'usagehost/UsageCouiWindow.kt').read_text()
k = (COMPONENTS / 'usagehost/UsageKawaseBlur.kt').read_text()
h = (COMPONENTS / 'usagehost/UsageWindow.kt').read_text()
checks = {}
def check(name, condition):
    checks[name] = bool(condition)
    assert condition, name

check('default details remain collapsed', 'var expanded by remember { mutableStateOf(false) }' in u)
main = re.search(r'val mainMetrics = listOf\((.*?)\)\n', u, re.S).group(1)
time = re.search(r'val timeMetrics = listOf\((.*?)\)\n', u, re.S).group(1)
metric_count = 1 + len(re.findall(r'UnifiedUsageMetric\.', main)) + 1 + len(re.findall(r'UnifiedUsageMetric\.', time))
check('eleven default metric rows, optional subagent separate', metric_count == 11 and 'if (usage.sessionStats.subagentCount > 0)' in u)
check('metric rows single-line 32dp help plus 4dp padding', 'Modifier.size(32.dp)' in r and '.padding(vertical = 2.dp)' in r and 'maxLines = 1, softWrap = false' in r)
check('headers and dividers retain dimensions', u.count('Modifier.size(22.dp)') == 2 and 'Arrangement.spacedBy(2.dp)' in u and 'padding(vertical = 6.dp)' in u and 'height(0.5.dp)' in u)
check('usage host, no global dialog replacement', 'UsageWindow(' in u and 'UsageCouiWindow(' in h and 'CouiDialog(' not in u)
check('single COUI scroll owner and fixed footer', 'Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())' in h and 'verticalScroll' not in u and 'testTag("usage-footer")' in h)
check('real material pipeline', 'rememberUsageKawaseBlur(checkNotNull(backdrop), colors.surface, material.blurRadius)' in w and 'rememberCouiMaterialEffect(material.mix, material.blend, material.blendMode)' in w and 'blur.draw(this, target, frameScale, sampleTranslation, dimAmount = colors.dimAmount)' in w)
check('all-edge non-IME system bars and cutout consumed by viewport',
      'val safeWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)' in w
      and 'val consumedBottomInset = safeWindowInsets.getBottom(density).toFloat()' in w
      and 'windowInsetsPadding(safeWindowInsets)' in w
      and 'WindowInsets.safeDrawing.only' not in w)
check('IME lift subtracts already-consumed bottom inset once',
      'val imeOffset = (animatedImeOffset - consumedBottomInset).coerceAtLeast(0f)' in w)
check('same net IME lift bounds and translates card',
      '(this.maxHeight - with(density) { imeOffset.toDp() } - padding).coerceAtLeast(0.dp)' in w
      and 'val imeTranslation = if (placement == CouiDialogPlacement.Bottom) imeOffset else imeOffset / 2f' in w
      and 'frameTranslation?.minus(imeTranslation)' in w)
check('bounded via ordinary constraints, not forced sizing', 'heightIn(max = minOf(maxCardHeight, availableHeight))' in w and 'requiredHeight' not in re.sub(r'//[^\n]*', '', w) and 'CouiDialogDefaults.maxHeight' not in w and 'CouiDialogDefaults.landscapeMaxHeight' not in w)
check('no hidden API or reflection', not any(t in w for t in ['RetainWhileComposed()', 'INVISIBLE_REFERENCE', 'getDeclaredMethod', 'resolveCouiCornerRadius']))
check('MIUIX usage-only safe local window, no global Composer changes', 'BoxWithConstraints(' in h and 'WindowInsets.safeDrawing' in h and 'heightIn(max = maxHeight)' in h and 'ComposerPanelDialog(' not in u)

# Default top-level children: header/divider + 7 metrics + spacer/header/divider
# + 4 time metrics + more row = 17 children (16 gaps), or 18 with subagent.
# Values cannot add lines to CompactMetricRow. Title wrapping is modelled separately.
def budget(font_scale=1.0, subagent=False, header_extra_lines=0, more_line_height=18):
    rows = metric_count + int(subagent)
    row = max(32, 20 * font_scale) + 4
    headers = 2 * max(22, 22 * font_scale) + 22 * font_scale * header_extra_lines
    body = 40 + rows * row + headers + 2 * 12.5 + 12 + (24 + more_line_height * font_scale) + (16 + int(subagent)) * 2
    footer = 20 + max(44, 20 * font_scale + 16)
    return {'body_dp': body, 'footer_dp': footer, 'total_dp': body + footer}
normal = budget()
optional = budget(subagent=True)
check('normal collapsed content exceeds old 600dp card cap', normal['total_dp'] > 632 - 32)
# Even a zero-height footnote line would still exceed 632 including the footer.
check('not dependent on assumed footnote line height', budget(more_line_height=0)['total_dp'] > 632)
scenarios = []
for name, viewport, kwargs in [
    ('portrait ample safe viewport', 760, {}),
    ('portrait subagent row', 760, {'subagent': True}),
    ('small window', 540, {}),
    ('large font', 760, {'font_scale': 2.0, 'subagent': True}),
    ('wrapped title', 760, {'header_extra_lines': 2}),
    ('landscape', 330, {}),
]:
    b = budget(**kwargs)
    # viewport input is AFTER top/horizontal safe insets and IME. Bottom 32 is
    # illustrative; production uses the original navigation-aware formula.
    card = max(0, viewport - 32)
    body_viewport = max(0, card - b['footer_dp'])
    scenarios.append({'name': name, **b, 'card_available_dp': card,
                      'body_viewport_dp': body_viewport,
                      'scroll_needed': b['body_dp'] > body_viewport})
check('ample space fits default and optional row', not scenarios[0]['scroll_needed'] and not scenarios[1]['scroll_needed'])
check('small font/window cases naturally scroll', scenarios[2]['scroll_needed'] and scenarios[3]['scroll_needed'] and scenarios[5]['scroll_needed'])
# Geometry in dp: safe insets exclude IME; keyboard height is measured from
# the full-window bottom and therefore overlaps the already-consumed nav area.
# Mirrors production expressions above (source contracts bind model to code).
def inset_geometry(nav, gesture, animated_ime, cutout_bottom=0, height=800, top=24):
    consumed = max(nav, cutout_bottom)
    adjusted = (32 - nav if nav > 0 else 0) if gesture else (60 - nav if nav > 0 else 32)
    visual_gap = adjusted if adjusted > 0 else 32
    lift = max(animated_ime - consumed, 0)
    card_bottom = height - consumed - visual_gap - lift
    available = max(height - top - consumed - lift - visual_gap, 0)
    return {'nav_dp': nav, 'gesture': gesture, 'animated_ime_dp': animated_ime,
            'cutout_bottom_dp': cutout_bottom, 'consumed_bottom_dp': consumed,
            'ime_lift_dp': lift, 'visual_gap_dp': visual_gap,
            'card_bottom_dp': card_bottom, 'available_height_dp': available,
            'top_limit_dp': top}

inset_scenarios = []
for nav, gesture in [(48, False), (24, True), (0, True)]:
    # Appearing and disappearing animation samples, including IME below nav.
    samples = [0, 12, 24, 48, 150, 300, 150, 48, 24, 12, 0]
    for ime in samples:
        g = inset_geometry(nav, gesture, ime)
        safe_bottom = 800 - max(nav, ime)
        assert g['card_bottom_dp'] == safe_bottom - g['visual_gap_dp'], g
        assert g['card_bottom_dp'] - g['available_height_dp'] == 24, g
        inset_scenarios.append(g)
check('nav48 gesture24 nav0 and IME show-hide geometry', len(inset_scenarios) == 33)
g = inset_geometry(48, False, 0)
check('three-button footer stays outside nav without footer-only patch',
      g['visual_gap_dp'] == 12 and g['card_bottom_dp'] == 740 and g['card_bottom_dp'] + 0 <= 752)
g = inset_geometry(48, False, 300)
check('IME300 nav48 lift252, not duplicate300', g['ime_lift_dp'] == 252 and g['card_bottom_dp'] == 488)
for ime in [0, 30, 300]:
    g = inset_geometry(24, True, ime, cutout_bottom=40)
    assert g['card_bottom_dp'] == 800 - max(40, ime) - g['visual_gap_dp'], g
    inset_scenarios.append(g)
check('bottom cutout union uses max not sum', inset_scenarios[-1]['consumed_bottom_dp'] == 40)
result = {'kind': 'source-contract-and-dp-budget-not-device-measurement', 'checks': checks,
          'normal': normal, 'optional_subagent': optional, 'scenarios': scenarios,
          'inset_scenarios': inset_scenarios}
print(json.dumps(result, indent=2, ensure_ascii=False))
if len(sys.argv) > 1:
    Path(sys.argv[1]).write_text(json.dumps(result, indent=2, ensure_ascii=False) + '\n')
