# Dynamic Droid — design system

Exact token values for every surface the island draws: compact pill, expanded card, gesture bar,
camera ring, stack list, settings preview and onboarding. All sizes are dp unless noted. Colours
are opaque ARGB.

## 1. Layout and spacing

| Token | Value | Used for |
|-------|-------|----------|
| `gap.xs` | 4 dp | inset between pill edge and +N bubble |
| `gap.sm` | 6 dp | leading/trailing gap inside compact pill |
| `gap.md` | 8 dp | card gap above gesture bar; card row gap |
| `gap.lg` | 12 dp | between icon and text in gesture bar card |
| `gap.xl` | 16 dp | side margin on expanded cards; stack list row padding |
| `gap.page` | 24 dp | window padding around bar/card |

## 2. Corner radii

| Token | Value | Used for |
|-------|-------|----------|
| `radius.capsule` | `bandHeight() / 2` | compact pill, idle pill, expanded card corners (concentric) |
| `radius.card` | 28 dp | expanded card corners (Apple's 44 pt concentric = outer radius minus margin) |
| `radius.row` | 16 dp | stack list rows, pressed state |
| `radius.glyph` | 12 dp | mode icon background in header row |
| `radius.art` | 10 dp | album art corner clamp |

The shell always uses `radius.capsule` for compact/idle/bar and `radius.card` for expanded. Corners
trail the shape while it moves (`IslandLiquid.cornerRadius`), never snap.

## 3. Type scale

| Token | Size | Weight | Feature | Used for |
|-------|------|--------|---------|----------|
| `type.display` | 28 sp | medium | tabular-nums | timer digits, home card clock |
| `type.title` | 16 sp | medium | — | card titles, order names |
| `type.body` | 14 sp | medium | — | status lines, subtitles |
| `type.label` | 12 sp | regular | — | action labels, step names |
| `type.status` | 13 sp | medium | — | compact pill label |
| `type.statusNumber` | 13 sp | medium | tabular-nums | compact pill value, countdown |
| `type.badge` | 9–9.5 sp | medium | — | +N count, order ETA |

All numbers that tick (timers, ETAs, download percent) use `font-variant-numeric: tabular-nums`
so they never jiggle. Primary text is `#FFFFFF`; secondary labels are `rgba(255,255,255,0.65)`.

## 4. Colour roles

| Role | Value | Used for |
|------|-------|----------|
| `colour.surface` | `#000000` | shell body, always opaque black in both themes |
| `colour.rim` | `#FFFFFF` at 18% alpha | one-pixel rim highlight on the shell |
| `colour.wash` | activity tint at 15% alpha | soft wash behind the card header |
| `colour.textPrimary` | `#FFFFFF` | titles, values |
| `colour.textSecondary` | `rgba(255,255,255,0.65)` | labels, subtitles |
| `colour.progress` | activity tint (wallpaper accent) | progress fills, timer rings, arcs |
| `colour.done` | activity tint | end-state round cap on progress tracks |
| `colour.glyph` | `#FFFFFF` | scenario glyphs (recording dot, timer clock, download arrow) |
| `colour.ink` | black or white depending on tint luminance | hairline rim on gesture bar |

The shell is never translucent at rest. The only translucency is the wash, rim, glow and the
expanded-card glass layer (wallpaper refraction, expanded only).

## 5. Elevation and glass

- No backdrop blur on the overlay (too expensive, per-frame allocation).
- Expanded card glass: `LiquidGlass` refraction with `frost={0.35} tint={0.08} aberration={3}`
  plus smoked obsidian tint `rgba(4,5,4,0.75)` and a 1 px `rgba(255,255,255,0.2)` specular rim.
- Glass surfaces stay under ~400 px; larger shells (playground panel, stage) use CSS
  `backdrop-filter: blur()` instead.
- A glass box that animates animates with `transform` (scale), never width, so the displacement
  map builds once.
- The page keeps an ambient depth layer (aurora + stage orbs) so glass has something to refract.
- Never flatten the page to a single solid fill.

## 6. Per-activity identity colours

| Activity | Tint source | Leading slot |
|----------|-------------|--------------|
| Music | album art primary colour | album thumb |
| Timer | amber (#FFB300) | clock glyph |
| Stopwatch | blue (#FF0080) | clock glyph |
| Download | blue (#FF0080) | download arrow |
| Charging | green (#FF32D74B) | bolt |
| Hotspot | teal | broadcast glyph |
| Recording | red (#FFFF453A) | record dot |
| Voice memo | red | record dot |
| Call | white/amber | phone glyph |
| Navigation | white | turn arrow |
| Alarm | white | clock glyph |
| Order | accent colour | app icon |
| Live score | accent colour | scoreboard |

## 7. Hit targets

| Token | Value | Rule |
|-------|-------|------|
| `touch.barHeight` | 44 dp | thumb-sized, grows upward from the bar only |
| `touch.barPadX` | 12 dp | pads each end of the bar touch box |
| `touch.stackBadge` | 44 dp | +N count at bar right end |
| `touch.control` | 48 dp | transport, pause, resume, cancel, stop, answer, decline |
| `touch.ringNotch` | 48 dp | camera ring stack notch |
| `touch.stackRow` | 56 dp | stack list row height |

The bar touch box is never a wide strip: it holds the bar itself plus 12 dp at each end, grows
upward into empty space, never inward over the keyboard. Android's bottom Home/Back/Recents
swipes still work over the bar.

## 8. Window geometry

| Token | Value | Rule |
|-------|-------|------|
| `compact.width` | 230 dp (250 dp on ≥414 dp screens) | pill width, clamped inside glyph side margin |
| `compact.height` | `bandHeight()` | status bar band height, flush with top edge |
| `idle.width` | 126 dp | hugs the sensor, clamped inside glyph side margin |
| `idle.height` | 37 dp | capsule |
| `expanded.width` | 380 dp | card width, keeps 8 dp side margin |
| `expanded.height` | band + content | varies by activity, min 104 dp |
| `circle.size` | 28 dp | limited width / minimal detached |
| `bar.width` | 116–140 dp | about a third of screen, clamped |
| `bar.height` | 7 dp (min 2 px) | drawn bar, under the 44 dp touch box |
| `glyph.sideMargin` | 82 dp | island never enters the clock/battery zone |

## 9. What this system replaces

Previously each activity and each style picked its own sizes, radii, type and colours inline in
`IslandView.draw*()`. This document is the single source. Code changes reference these tokens by
name so a future pass can move them into a `DesignTokens` class without touching call sites.
