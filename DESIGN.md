---
name: Venus Local
description: Cloud-free home battery dashboard; the web UI, grown from the Android app's visual system
colors:
  night: "#07090C"
  rail: "#0B0E12"
  surface: "#14171C"
  surface-high: "#1C2027"
  surface-highest: "#262B33"
  outline: "#2E343D"
  text-primary: "#F2F4F7"
  text-secondary: "#9AA3AE"
  text-tertiary: "#7E8794"
  ring-cyan: "#3DD6D0"
  ring-cyan-dim: "#1F6F6C"
  on-cyan: "#06211F"
  charging-green: "#4CD787"
  discharging-amber: "#FFB547"
  danger-red: "#FF6B6B"
  danger-soft: "#FFC2C2"
  backup-violet: "#A78BFA"
  grid-slate: "#7FA3C6"
  solar-yellow: "#FFD84D"
typography:
  display:
    fontFamily: "Roboto Flex, system-ui, sans-serif"
    fontSize: "60px"
    fontWeight: 400
    lineHeight: 1
    letterSpacing: "-0.03em"
    fontFeature: "tnum"
    fontVariation: "'opsz' 96"
  display-phone:
    fontFamily: "Roboto Flex, system-ui, sans-serif"
    fontSize: "50px"
    fontWeight: 400
    lineHeight: 1
    letterSpacing: "-0.03em"
    fontFeature: "tnum"
  empty-title:
    fontFamily: "Roboto Flex, system-ui, sans-serif"
    fontSize: "28px"
    fontWeight: 550
    letterSpacing: "-0.02em"
  figure:
    fontFamily: "Roboto Flex, system-ui, sans-serif"
    fontSize: "30px"
    fontWeight: 500
    letterSpacing: "-0.02em"
    fontFeature: "tnum"
  title:
    fontFamily: "Roboto Flex, system-ui, sans-serif"
    fontSize: "24px"
    fontWeight: 550
    letterSpacing: "-0.01em"
  status:
    fontFamily: "Roboto Flex, system-ui, sans-serif"
    fontSize: "20px"
    fontWeight: 550
    fontFeature: "tnum"
  brand:
    fontFamily: "Roboto Flex, system-ui, sans-serif"
    fontSize: "16px"
    fontWeight: 600
  body:
    fontFamily: "Roboto Flex, system-ui, sans-serif"
    fontSize: "15px"
    fontWeight: 400
    lineHeight: 1.45
    fontFeature: "tnum"
  row:
    fontFamily: "Roboto Flex, system-ui, sans-serif"
    fontSize: "14px"
    fontWeight: 400
    fontFeature: "tnum"
  heading:
    fontFamily: "Roboto Flex, system-ui, sans-serif"
    fontSize: "14px"
    fontWeight: 600
    letterSpacing: "0.01em"
  caption:
    fontFamily: "Roboto Flex, system-ui, sans-serif"
    fontSize: "13px"
    fontWeight: 400
  label:
    fontFamily: "Roboto Flex, system-ui, sans-serif"
    fontSize: "12px"
    fontWeight: 400
  chart-label:
    fontFamily: "Roboto Flex, system-ui, sans-serif"
    fontSize: "11px"
    fontWeight: 400
rounded:
  xs: "6px"
  sm: "8px"
  md: "12px"
  pill: "999px"
spacing:
  xs: "4px"
  sm: "8px"
  row: "12px"
  md: "16px"
  card-y: "24px"
  card-x: "24px"
  page: "32px"
components:
  button-primary:
    backgroundColor: "{colors.ring-cyan}"
    textColor: "{colors.on-cyan}"
    typography: "{typography.row}"
    rounded: "{rounded.sm}"
    padding: "8px 16px"
  button-ghost:
    textColor: "{colors.ring-cyan}"
    typography: "{typography.row}"
    rounded: "{rounded.sm}"
    padding: "6px 8px"
  card:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.md}"
    padding: "24px"
  battery-chip:
    backgroundColor: "{colors.rail}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.md}"
    padding: "8px 20px 8px 8px"
  battery-chip-selected:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.md}"
  tab:
    textColor: "{colors.text-secondary}"
    typography: "{typography.row}"
    padding: "0 12px"
    height: "60px"
  segmented:
    backgroundColor: "{colors.rail}"
    rounded: "{rounded.sm}"
    padding: "3px"
  segmented-selected:
    backgroundColor: "{colors.surface-highest}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.xs}"
    padding: "5px 12px"
  row:
    textColor: "{colors.text-primary}"
    typography: "{typography.row}"
    padding: "11px 0"
  tooltip:
    backgroundColor: "{colors.surface-highest}"
    textColor: "{colors.text-primary}"
    typography: "{typography.caption}"
    rounded: "{rounded.sm}"
    padding: "10px 12px"
---

# Design System: Venus Local

<!-- Web UI system. Grown from the Android app (core/designsystem) and settled by the first
high-fidelity mock of the dashboard. Where the phone app still differs,
the difference is noted; the app is not bound by this file. -->

## Overview

**Creative North Star: "The Home Dashboard"**

Friendly and plain. The first thing anyone sees is how the battery is: the battery's own light ring,
large, with the stored energy inside it, a word for what it is doing and when it will be full or
reach its reserve. Everything else on the page is the day's evidence around that ring: the charge
curve of the last 24 hours, the power at each sample point, the events that explain the dips. Anything
technical sits a level down. The household member who never set up the server can read it from
across the kitchen.

The world is a near-black night with surfaces one step lighter, lifted by soft low shadows, and a
single lit colour that means something: green while the battery charges, amber while it supplies,
cyan while it holds. Colour is information, never decoration. Numbers keep their width (tabular
figures) and units are set at half size, like a readout. The system is crisp and compact (8 and
12 px corners, dense rows) so a laptop shows the whole battery at once; dark is the primary theme
and the light theme is its inversion, checked for contrast.

Rejected: the Marstek look (rainbow charge bar, 3D house render, vendor imagery) and the engineer
console of the community endpoint UI (colour-coded card headers, raw keys and dense tables up front).

**Key Characteristics:**
- Near-black night, one surface step, soft low shadows; dark first.
- The charge ring is the page: activity colour, reserve zone, a tick travelling with the energy.
- The charge curve is coloured by what the battery did; events are marked on it and linked to the list.
- Big readouts with half-size units and tabular figures; plain words under every value.
- Motion only where energy moves or a value arrives, once, short, without bounce.

## Colors

A night palette of cool greys with a handful of meaning colours, each tied to one thing in the house.

### Primary
- **Ring Cyan** (#3DD6D0): Venus Local's own colour, after the light ring on the battery's front.
  Main buttons, links, focus rings, the selected tab, and the battery while it holds (ring, curve).
- **Ring Cyan Dim** (#1F6F6C): text selection and fills behind cyan content.
- **On Cyan** (#06211F): text on a cyan button.

### Secondary
- **Charging Green** (#4CD787): the battery is charging: ring, status line, curve segments, online dot.
- **Discharging Amber** (#FFB547): the battery is supplying: ring, status, curve segments; also
  outages (bands at 7 % on charts), warnings, the reserve zone and low-battery markers.
- **Danger Red** (#FF6B6B): problems only: a battery not answering, errors. **Danger Soft**
  (#FFC2C2) is the text on a red notice tint.

### Tertiary
- **Grid Slate** (#7FA3C6): the grid in power charts (what the battery takes from the grid).
- **Backup Violet** (#A78BFA): the backup socket (what it pulls).
- **Solar Yellow** (#FFD84D): solar input, on models that have it.

### Neutral
- **Night** (#07090C): page background. **Rail** (#0B0E12): unselected chips, segmented tracks,
  the phone tab bar.
- **Surface** (#14171C): cards. **Surface High** (#1C2027): ring and chart tracks, dividers.
  **Surface Highest** (#262B33): selected segment, tooltip, mini-ring track.
- **Outline** (#2E343D): selected chip border, crosshair, hairlines.
- **Text Primary** (#F2F4F7), **Text Secondary** (#9AA3AE), **Text Tertiary** (#7E8794): values,
  labels and explanations, hints and chart labels. The app's tertiary (#626B76) is too dark for small
  text on the web surface (under 4.5:1); the web uses #7E8794.

### Named Rules
**The Colour Means Something Rule.** Every colour on screen answers "what is energy doing?" or "is
something wrong?". No decorative colour, no colour-coded card headers.

**The One Lit Colour Rule.** The battery's current state shows in one colour at a time (ring, status,
strip ring, the "now" end of the curve); the rest of the screen stays neutral.

**The Curve Tells What Happened Rule.** The charge curve is coloured segment by segment by what the
battery did: green rising, amber falling, cyan holding.

## Typography

**Font:** Roboto Flex (self-hosted variable font, the app's Roboto family with optical sizes), with
system-ui and sans-serif as fallbacks. The build needs its Cyrillic subset too (Ukrainian).

**Character:** one plain, legible family for everything, with tabular figures wherever numbers live
and the large optical size for the big readout, so readouts sit still while they update.

### Hierarchy
- **Display** (400, 60px, line-height 1, -0.03em, opsz 96): the stored energy inside the ring. 50px on phones.
- **Empty title** (550, 28px): the one heading of an empty page ("Waiting for your battery").
- **Figure** (500, 30px): figures in summary cards (charged / delivered today).
- **Title** (550, 24px): the name of a setting's current value (the mode).
- **Status** (550, 20px): what the battery is doing, in its activity colour.
- **Body** (400, 15px / 1.45): page text.
- **Row** (400, 14px): row labels and values, tabs (500), buttons (550), events.
- **Heading** (600, 14px): card titles ("Last 24 hours", "Mode", "Today").
- **Caption** (13px): explanations, legends, secondary lines. **Label** (12px): chips, axis labels.
  **Chart label** (11px): ticks inside charts.

### Named Rules
**The Still Numbers Rule.** Every live number uses tabular figures and a fixed slot, so nothing on the
page jumps when a value changes or a detail line comes and goes.

**The Small Unit Rule.** Units sit beside the value at half its size and in secondary text: the
number is the message.

## Layout

Top bar (60px): logo and name, the battery's tabs, the server menu on the right. Under it the battery
strip, one chip per battery with a live mini ring (hidden with one battery; scrolls with an edge fade
when there are many). The page is a 3-column grid (430px + 1fr + 1fr, 16px gaps, 32px page margin,
max 1520px): row one is the ring card beside the chart card spanning two columns; row two holds
three equal cards (Today, Mode, Recent). Cards stretch to equal height per row.

Every margin, padding, gap and fixed height sits on a 4px grid (2px only as a nudge inside a small
control); icon-to-label gaps are 8 or 10.

Phones (under 760px): one column, 16px margins, the tabs move to a fixed bottom bar with icons
(64px), the ring shrinks to 248px, cards get 16px padding. Battery strip scrolls sideways.

## Elevation & Depth

Surfaces lift off the night with one soft, low shadow (`0 1px 2px rgba(0,0,0,.45), 0 6px 18px -6px
rgba(0,0,0,.5)`); the same shadow marks the selected battery chip and menus. Inside a card depth is
tonal: dividers in Surface High, never a second shadow. The app itself is flat (tonal steps only).

### Named Rules
**The Gentle Lift Rule.** One shadow, soft and low; a card never floats, glows or casts colour, and
cards never nest.

## Shapes

Crisp rounded rectangles: 12px for cards, battery chips and menus; 8px for buttons, the segmented
control, tooltips and notices; 6px for segments and menu items; pills for status dots. Rings and
chart lines use round caps. (The app uses 12 / 16 / 20px.)

## Components

### Buttons
- **Primary:** Ring Cyan fill, On Cyan text, 550 weight, 8px corners, 8px 16px padding; brightens on
  hover, gives 2 % when pressed. One per view at most.
- **Ghost:** cyan text ("Apply"); faint cyan tint on hover. A card's way into its page is an arrow
  icon button in its header.
- **Quiet / Danger:** secondary or red text, a Surface High or faint red tint on hover (Cancel, Delete rule).
- **Busy:** a spinner over the label, which keeps its room, so nothing beside it moves.
- **Disabled:** Surface High fill, tertiary text, no hover. A control that can't work at all (the
  battery or the server away) is not shown rather than shown disabled.

### Battery chips (strip)
Mini ring (40px, 4px stroke, percentage inside) + name + one line of what it's doing. Unselected on
Rail; selected on Surface with an Outline border and the lift shadow. A battery not answering shows
an empty ring with a dash and "Not answering · 18 min".

### Cards / Containers
- **Corner Style:** 12px. **Background:** Surface on Night. **Shadow:** the one lift.
- **Header:** title (Heading) left, a ghost action or segmented control right, 14px below.
- **Rows:** label with a 18px line icon in secondary text, value right, Surface High dividers.

### Charge Ring (signature)
300px (248 on phones), 16px stroke on a Surface High track, round cap, starting at 12 o'clock. The
arc takes the activity colour; the 0–12 % reserve part of the track is tinted amber with a notch and
a "12 %" label. Inside: the stored kWh (Display) and "80 % of 5.12 kWh". On open the arc sweeps to
the charge (1.2 s) and the kWh counts up (1 s), once; then a small white tick travels along the arc
in the direction of energy (forward charging, backward supplying, still at rest). A battery not
answering shows the track only, a dash and "No live values".

### Charge chart "Last 24 hours" (signature)
Charge curve over 24 h coloured by activity segment, faint cyan area, y ticks at 0 / 50 / 100 %, a
dotted reserve line with a faint amber zone under it, outage bands in amber with their times, event
markers (5px rings in their event colour) on the curve, a pulsing dot at now. Under it a small
**Power** chart on the same time axis: two thin lines with a dot per sample point, Used (violet) and
From the grid (slate), with the current values in its legend. Hover or arrow keys move one crosshair
through both and show a tooltip (time, charge, grid, used); the matching event row lights up, and
hovering an event row enlarges its marker. On open the curve reveals left to right (1.1 s), once.

### Events list
Rows of a 28px tinted icon tile in the event's colour, title, one plain secondary line, time on the
right. Newest first, four on the dashboard.

### Notices
The connection banner: red at 8 % with Danger Soft text, a leading icon and the app's words. A change
that didn't go through says so where it happened: an alert icon and the app's message in Danger Soft
under the control. Busy is a spinner at the control, never a sentence.

### Switch, Slider, Segmented
- **Switch:** 40 × 24 pill, Surface Highest off, Ring Cyan on with an On Cyan knob that slides 16px.
- **Slider:** 6px pill track, filled in the meaning's colour (green for UPS charging, the rule's
  action colour), a 20px white knob with the lift. It sends on letting go (pointer or key), never
  while dragging; a spinner sits in a fixed 16px slot beside it while the battery hasn't confirmed.
- **Segmented:** Rail (or Surface with a hairline inside a Rail panel) with 4px padding; the chosen
  segment on Surface Highest, in the action's colour when it stands for one.

### Mode cards
Two side by side (one column on phones, the current first): a 44px icon tile, the mode's name
(Status size), the app's description. The current mode has a 2px cyan outline, a cyan icon tile and a
check; the others an Apply ghost button. While switching, the outline and a spinner move to the
target. UPS carries its charging power slider while it is the mode.

### Schedule (signature)
A week picker (short day, date, a 4px bar with the day's rules), the day as a 24 h strip on Rail
(64px, hour hairlines, blocks in the action colour: green charge, amber discharge, cyan automatic,
faint when off; a white now line on today), the hours under it, then rule rows: time (Status size),
days, the action in its colour, a switch. A row opens its editor in place on Rail with a hairline:
hour and minute selects, day toggles with Every day / Weekdays / Weekends, the action, the power
slider within its range; Save, Cancel, Delete rule. The edited rule's block lifts (taller, a white
ring) and follows the edit as it's made.

### Navigation
Tabs in the top bar: secondary text, current tab in primary text with a 2px cyan underline. The
server menu is a disclosure with a status dot. On phones the tabs become a bottom bar of icon +
label, the current one marked by a cyan line at the top.

## Do's and Don'ts

### Do:
- **Do** colour the ring, status and the "now" end of the curve by activity: green charging
  (#4CD787), amber supplying (#FFB547), cyan holding (#3DD6D0).
- **Do** use tabular figures for every live number, half-size units, and a fixed slot per value.
- **Do** use the app's own words only (its strings in both languages); no explanatory sentences of
  the page's own.
- **Do** make sample and preview data add up (power = charging, kWh = % of capacity), so the page
  can be trusted.
- **Do** play arrival motion once (under 1.3 s, ease-out), keep live motion to the ring tick and the
  now pulse, and honour reduced motion.
- **Do** theme the browser's own surfaces: selection, focus ring, scrollbar.

### Don't:
- **Don't** use the Marstek look: no rainbow charge bar, no 3D house render, no vendor imagery.
- **Don't** build an engineer console: no colour-coded card headers, no raw keys or dense tables up front.
- **Don't** use colour that doesn't mean something about energy or a problem.
- **Don't** show a value that may be outdated or unconfirmed: a battery not answering shows "—" and
  "Last confirmed …", a pending change shows as pending.
- **Don't** nest cards, put an eyebrow label over a heading, or use emoji or glyphs as icons.
