---
name: Conduit
description: Category-standard connector platform — cool paper, navy ink, one blue accent, pipeline as proof.
colors:
  ink: "#0b1220"
  ink-soft: "#3c4a60"
  paper: "#f4f6f8"
  paper-elevated: "#ffffff"
  line: "#d7dee8"
  line-strong: "#b7c3d2"
  accent: "#2f5bff"
  accent-hover: "#2448d6"
  accent-ink: "#ffffff"
  accent-soft: "#e8eeff"
  muted: "#5c6b80"
  warn: "#9a5b00"
  warn-bg: "#fff6e8"
  danger: "#b42318"
  danger-bg: "#fef3f2"
  ok: "#067647"
  ok-bg: "#ecfdf3"
  run: "#175cd3"
  run-bg: "#eff4ff"
  scrollbar: "#8ea0b8"
  secondary-hover: "#eef2f6"
  pre-text: "#e8eef8"
  band-ink-copy: "#d5deea"
  stage-ok-line: "#abefc6"
  stage-run-line: "#b2ccff"
  stage-fail-line: "#fecdca"
  stage-skipped: "#f2f4f7"
  mark-trace: "#8fb0ff"
typography:
  display:
    fontFamily: "'Schibsted Grotesk', 'Golos Text', sans-serif"
    fontSize: "clamp(2rem, 4vw, 3.4rem)"
    fontWeight: 700
    lineHeight: 1.08
    letterSpacing: "-0.03em"
  headline:
    fontFamily: "'Schibsted Grotesk', 'Golos Text', sans-serif"
    fontSize: "clamp(1.5rem, 2.4vw, 2.1rem)"
    fontWeight: 600
    lineHeight: 1.08
    letterSpacing: "-0.03em"
  title:
    fontFamily: "'Schibsted Grotesk', 'Golos Text', sans-serif"
    fontSize: "clamp(1.7rem, 3vw, 2.3rem)"
    fontWeight: 700
    lineHeight: 1.08
    letterSpacing: "-0.03em"
  login-title:
    fontFamily: "'Schibsted Grotesk', 'Golos Text', sans-serif"
    fontSize: "1.8rem"
    fontWeight: 700
    lineHeight: 1.08
    letterSpacing: "-0.03em"
  body:
    fontFamily: "'Schibsted Grotesk', 'Golos Text', sans-serif"
    fontSize: "1rem"
    fontWeight: 400
    lineHeight: "normal"
    letterSpacing: "normal"
  lead:
    fontFamily: "'Schibsted Grotesk', 'Golos Text', sans-serif"
    fontSize: "1.05rem"
    fontWeight: 400
    lineHeight: 1.55
    letterSpacing: "normal"
  label:
    fontFamily: "'Schibsted Grotesk', 'Golos Text', sans-serif"
    fontSize: "0.8rem"
    fontWeight: 400
    lineHeight: "normal"
    letterSpacing: "0.02em"
  mono:
    fontFamily: "'Spline Sans Mono', ui-monospace, monospace"
    fontSize: "0.74rem"
    fontWeight: 500
    lineHeight: "normal"
    letterSpacing: "normal"
rounded:
  skip: "8px"
  control: "10px"
  panel: "16px"
  pill: "999px"
spacing:
  xs: "0.5rem"
  sm: "0.75rem"
  md: "1rem"
  lg: "1.5rem"
  xl: "3.5rem"
  header: "4.25rem"
components:
  button-primary:
    backgroundColor: "{colors.accent}"
    textColor: "{colors.accent-ink}"
    rounded: "{rounded.control}"
    padding: "0.65rem 1rem"
  button-primary-hover:
    backgroundColor: "{colors.accent-hover}"
    textColor: "{colors.accent-ink}"
    rounded: "{rounded.control}"
    padding: "0.65rem 1rem"
  button-secondary:
    backgroundColor: "{colors.paper-elevated}"
    textColor: "{colors.ink}"
    rounded: "{rounded.control}"
    padding: "0.65rem 1rem"
  button-secondary-hover:
    backgroundColor: "{colors.secondary-hover}"
    textColor: "{colors.ink}"
    rounded: "{rounded.control}"
    padding: "0.65rem 1rem"
  button-ghost:
    backgroundColor: "transparent"
    textColor: "{colors.ink-soft}"
    rounded: "{rounded.control}"
    padding: "0.65rem 0.55rem"
  button-lang-active:
    backgroundColor: "{colors.ink}"
    textColor: "#ffffff"
    rounded: "{rounded.control}"
    padding: "0.65rem 1rem"
  button-link:
    backgroundColor: "{colors.paper-elevated}"
    textColor: "{colors.ink}"
    rounded: "{rounded.control}"
    padding: "0.6rem 0.9rem"
  input:
    backgroundColor: "{colors.paper-elevated}"
    textColor: "{colors.ink}"
    rounded: "{rounded.control}"
    padding: "0.6rem 0.7rem"
  stage-panel:
    backgroundColor: "{colors.paper-elevated}"
    textColor: "{colors.ink}"
    rounded: "{rounded.panel}"
    padding: "1rem"
  login-card:
    backgroundColor: "{colors.paper-elevated}"
    textColor: "{colors.ink}"
    rounded: "{rounded.panel}"
    padding: "1.5rem"
    width: "min(28rem, 100%)"
  stage-pick-active:
    backgroundColor: "{colors.accent-soft}"
    textColor: "{colors.ink}"
    rounded: "{rounded.control}"
    padding: "0.4rem 0.5rem"
    typography: "{typography.mono}"
  header:
    backgroundColor: "rgb(244 246 248 / 0.92)"
    textColor: "{colors.ink}"
    height: "{spacing.header}"
    padding: "0.75rem 1.5rem"
---

# Design System: Conduit

## Overview

**Creative North Star: "The Category-Standard Control Plane"**

Conduit ships as a connector-platform product surface: a cool light ground, navy ink, and a single blue accent. The public landing persuades with the real pipeline; login and the signed-in screens operate the same system at working density. English and Russian share the same chrome, with Schibsted Grotesk for Latin and Golos Text covering Cyrillic.

Proof lives in product panels and hairline rules. The landing’s selectable stage panel is the signature object. Operate screens drop the elevated card language and stack work on paper with hairline section rules. Status uses a small semantic set for warning, danger, success, and running. The sticky header is translucent paper with a 12px blur.

**Key Characteristics:**
- Cool paper ground (`#f4f6f8`) with navy ink (`#0b1220`) and one blue accent (`#2f5bff`)
- Schibsted Grotesk + Golos Text for UI; Spline Sans Mono for landing stage names, YAML, and logs
- Hairline rules (`1px` `#d7dee8`) as the primary separator
- Selectable pipeline panel on the landing; Operate work-blocks at working density
- Equal English and Russian chrome, including the language switch

## Colors

A cool, low-chroma paper field, navy text, and one electric blue for primary action.

### Primary
- **Signal Blue** (`#2f5bff`): Primary buttons, caret, and the 2px focus ring. Hover deepens to `#2448d6`. Soft fill `#e8eeff` marks the selected landing stage. White (`#ffffff`) sits on the accent.

### Neutral
- **Navy Ink** (`#0b1220`): Body text, brand, active language chip, skip-link, trust band, and code-block ground.
- **Soft Ink** (`#3c4a60`): Lead paragraphs, header nav, ghost labels.
- **Muted Slate** (`#5c6b80`): Captions, meta, metric labels, inactive stage indexes.
- **Cool Paper** (`#f4f6f8`): Page ground and scrollbar track.
- **Elevated Paper** (`#ffffff`): Stage panel, login card, inputs, stage chips, secondary buttons.
- **Hairline** (`#d7dee8`): Default rules and panel borders.
- **Strong Hairline** (`#b7c3d2`): Input and secondary-button borders.
- **Scrollbar Thumb** (`#8ea0b8`): Themed scrollbar.
- **Secondary Hover** (`#eef2f6`): Secondary button hover fill.
- **Code Text** (`#e8eef8`): Text on navy `pre` blocks.
- **Band Copy** (`#d5deea`): Body copy on the navy trust band.
- **Mark Trace** (`#8fb0ff`): Connector traces on the navy brand mark.

### Status
- **Warn** (`#9a5b00` on `#fff6e8`): Warning banners.
- **Danger** (`#b42318` on `#fef3f2`): Error banners and failed stages. Failed stage border `#fecdca`.
- **Ok** (`#067647` on `#ecfdf3`): Success banners and successful stages. Success stage border `#abefc6`.
- **Run** (`#175cd3` on `#eff4ff`): Running and waiting stages. Run/wait border `#b2ccff`.
- **Skipped** (`#f2f4f7`): Skipped pipeline stages.

### Named Rules
**The One Accent Rule.** Signal Blue is the only brand accent. Navy, paper, and hairlines carry structure; status colors appear only on banners and pipeline chips.

**The Hairline Rule.** Separation is a 1px hairline. Operate sections open with a top rule; landing grids and logs use the same line.

## Typography

**Display Font:** Schibsted Grotesk, with Golos Text for Cyrillic (`sans-serif` fallback)
**Body Font:** Schibsted Grotesk, with Golos Text for Cyrillic
**Label/Mono Font:** Spline Sans Mono (`ui-monospace` fallback)

**Character:** A compact grotesque UI face with a matching Cyrillic companion. Mono is reserved for landing stage names, Manifest YAML, and log payloads.

### Hierarchy
- **Display** (700, `clamp(2rem, 4vw, 3.4rem)`, 1.08, `-0.03em`): Landing hero headline.
- **Headline** (600, `clamp(1.5rem, 2.4vw, 2.1rem)`, 1.08, `-0.03em`): Section headings.
- **Title** (700, `clamp(1.7rem, 3vw, 2.3rem)`, 1.08, `-0.03em`): Operate page titles. Login title is 1.8rem at the same weight and tracking.
- **Body** (400, 1rem): Default UI copy. Lead copy on the landing is 1.05rem / 1.55, Soft Ink, max 62ch.
- **Label** (400, 0.8rem, `0.02em`): Panel notes, metric labels, timestamps. Brand descriptor is 0.75rem / 500, Muted Slate.
- **Mono** (500, 0.74rem): Landing stage picks. Stage-story names are 0.86rem mono. `pre` is 0.8rem / 1.45 mono.

`h3` uses the display family, `-0.03em` tracking, and 1.08 line-height; size and weight follow the user-agent heading default (computed 18.72px / 700 at 16px root).

### Named Rules
**The Cyrillic Companion Rule.** Golos Text is loaded only for Cyrillic ranges and sits behind Schibsted Grotesk in both display and sans stacks, so Russian copy keeps the same metrics.

**The Mono-for-Pipeline Rule.** Spline Sans Mono names landing stages and renders YAML and logs. Operate pipeline chips currently inherit the sans stack.

## Layout

Content columns cap at 1180px with 1.5rem side padding. The landing hero is a two-column grid (`minmax(0, 1.05fr) minmax(18rem, 0.95fr)`) with 2.5rem gap and 4.5rem / 3.5rem vertical padding. Bands, the close band, footer, and Operate `.page` share the 1180px measure; bands pad 3.5rem 1.5rem, Operate pages start at 1.75rem top. The sticky header is at least 4.25rem tall.

Landing trust content is a three-column grid; stage story is two columns. Operate create/list is a two-column grid of work-blocks. Metrics tiles use `repeat(auto-fit, minmax(140px, 1fr))`.

At 900px the hero, grids, trust grid, and stage story collapse to one column; the header wraps and in-page nav takes a full row; hero padding tightens to 1.4rem / 1.5rem. At 520px header action buttons tighten inline padding to 0.55rem.

Rhythm is rem-based: 0.5rem control clusters, 0.75rem toolbars and form gaps, 1rem panel padding and grid gaps, 1.5rem page gutters, 3.5rem band padding.

## Elevation & Depth

Depth is sparse. The page is flat paper. The landing stage panel and the login card lift with `0 10px 30px rgb(11 18 32 / 0.06)` over a 1px hairline. Operate work-blocks, metric tiles, and pipeline logs stay shadowless and sit on the paper with a top hairline. The sticky header uses `rgb(244 246 248 / 0.92)` and `backdrop-filter: blur(12px)`.

### Shadow Vocabulary
- **Panel lift** (`box-shadow: 0 10px 30px rgb(11 18 32 / 0.06)`): Landing stage panel and login card only.

### Named Rules
**The Two Lifted Surfaces Rule.** Only the landing proof panel and the login card carry the panel-lift shadow. Operate stays flat.

## Shapes

Controls, inputs, stage chips, banners, `pre` blocks, and link-buttons use a 10px corner. The stage panel and login card use 16px. The skip link uses 8px. The brand mark is a 32×32 SVG with an 8px rounded square. Scrollbar thumbs are fully rounded (`999px`). `--radius: 12px` is declared on `:root` and unused; shipped corners follow 8 / 10 / 16.

Borders are 1px. Hairline `#d7dee8` for panels and chips; strong hairline `#b7c3d2` for fields and secondary actions. Primary buttons stroke with the accent fill.

## Components

Restrained and product-like: solid primary, outlined secondary, hairline fields, compact ghost chrome.

### Buttons
- **Shape:** Gently rounded (10px), 1px border, weight 600, padding `0.65rem 1rem`.
- **Primary:** Signal Blue fill and stroke, white label. Hover `#2448d6`. Disabled opacity 0.45.
- **Secondary:** Elevated paper, navy label, strong hairline. Hover `#eef2f6` fill and Soft Ink border.
- **Ghost:** Transparent, Soft Ink, tighter inline padding `0.55rem`. Hover navy label on `rgb(11 18 32 / 0.05)`.
- **Language active:** Navy fill and stroke, white label.
- **Link button:** Same geometry as secondary, padding `0.6rem 0.9rem`. Hover border becomes navy.
- **Focus:** 2px Signal Blue outline, 3px offset, on every control.

### Chips
- **Landing stage pick:** Full-width ghost-like control, mono 0.74rem / 500, index in Muted Slate. Active and hover fill Accent Soft.
- **Operate stage chip:** White fill, hairline, 10px, min-width 132px. Status fills use the status backgrounds and matching borders.
- **Language switch:** Ghost for the idle locale; navy chip for the active locale.

### Cards / Containers
- **Stage panel / login card:** Elevated paper, 1px hairline, 16px, panel-lift shadow. Stage panel padding 1rem; login card 1.5rem and `min(28rem, 100%)`.
- **Work-block:** Transparent, no radius, no shadow, top hairline. First Operate block drops the top rule.
- **Trust / stage story cells:** Padding `1rem 0` and a top hairline. On the navy band the rule is `rgb(255 255 255 / 0.16)`.

### Inputs / Fields
- **Style:** White fill, strong hairline, 10px, padding `0.6rem 0.7rem`, navy text. Labels stack at weight 500 with 0.35rem gap. Textareas use mono and min-height 8rem.
- **Focus:** Shared 2px accent outline.
- **Error / Disabled:** Errors are danger-on-danger-bg banners with 10px corners. Disabled buttons fade to 0.45.

### Navigation
Sticky paper header, 1px bottom hairline, brand mark 1.7rem plus product name and 0.75rem descriptor. Landing nav links are Soft Ink, weight 500, no underline; hover becomes navy. Header actions hold the language switch and Sign in (or Sign out / Back as secondary). Operate header drops in-page links.

### Pipeline Stage Panel
The landing proof object: elevated 16px panel, muted caption, two-column mono stage rail with padded indexes (`01`–`12`), then a readout under a top hairline. Selecting a stage swaps the mono name and explanation. With motion allowed, the readout enters over 280ms on `cubic-bezier(0.16, 1, 0.3, 1)`.

## Do's and Don'ts

### Do:
- **Do** keep Cool Paper (`#f4f6f8`), Navy Ink (`#0b1220`), and Signal Blue (`#2f5bff`) as the standing palette.
- **Do** set UI in Schibsted Grotesk with Golos Text for Cyrillic, and Spline Sans Mono for landing stage names, YAML, and logs.
- **Do** separate regions with 1px hairlines (`#d7dee8`).
- **Do** lift only the landing stage panel and login card with `0 10px 30px rgb(11 18 32 / 0.06)`.
- **Do** round controls to 10px and those two panels to 16px.
- **Do** keep English and Russian on the same chrome, including the language switch.
- **Do** run Operate screens as hairline work-blocks at working density.
- **Do** theme selection (`#e8eeff`), caret (`#2f5bff`), focus (`2px` accent, `3px` offset), and scrollbars (`#8ea0b8` on paper).

### Don't:
- **Don't** introduce a second brand accent.
- **Don't** put Operate work-blocks on elevated cards.
- **Don't** treat `--radius: 12px` as a shipped corner; it is unused.
- **Don't** invent a logo wall, customer marks, or metric proof on the public site.
- **Don't** show secret values in the interface.
- **Don't** present GitHub as the runtime source of truth.
