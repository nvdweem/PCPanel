# PCPanel lighting protocol

How the app tells a PCPanel what to light, as `OutputInterpreter` writes it, plus what the firmware does with
values the app does not send. Every report is a 64-byte HID output report (report id 0), zero-padded.
`LightingFrames` decodes the same codes for the lighting trace, so a change here belongs in both.

## Mini and Pro

Byte 0 is the model's prefix: **`5` for the Pro, `6` for the Mini**. Byte 1 says what the report addresses:

| Byte 1 | Addresses | Pro | Mini |
|---|---|---|---|
| `0` | sliders (`CUSTOM_SLIDER`) | 4 slots | – |
| `1` | slider labels (`CUSTOM_SLIDER_LABEL`) | 4 slots | – |
| `2` | knobs (`CUSTOM_KNOB`) | 5 slots | 4 slots |
| `3` | logo (`CUSTOM_LOGO`) | 1 entry | – |
| `4` | whole panel (`MODE_LIGHT_ANIMATION`) | yes | yes |

### Whole panel (`[prefix, 4, mode, …]`)

| Mode | Meaning | Following bytes |
|---|---|---|
| `1` / `2` | rainbow, horizontal / vertical | phase shift, saturation (`-1`), brightness, speed, reverse |
| `3` | wave | hue, saturation (`-1`), brightness, speed, reverse, bounce |
| `4` | breath | hue, saturation (`-1`), brightness, speed |
| `2` (Pro) / `5` (Mini) | one static color | R, G, B |

The static-color code differs per model, and on the Pro it shares its number with vertical rainbow; never send one
model's report to the other.

### Per-control slots (`[prefix, 0..2, slot, slot, …]`)

In `CUSTOM` lighting each control gets a 7-byte slot (`SLOT_LENGTH`): a style byte, then room for two colors.
An all-zero slot keeps the light's last color, which is why the app sends a light that is off as static black.

| Style | Knob | Slider | Slider label |
|---|---|---|---|
| `1` | one color (`COLOR_STATIC`); the second color is ignored | two colors: first at the **bottom**, second at the **top** | one color |
| `2` | volume gradient (`COLOR_GRADIENT`): the whole ring shows one color between the two, by the knob's position | two colors as style `1`, the slider's **brightness following its position** — **not used by the app** | – |
| `3` | not applied: the report is dropped and the panel keeps what it showed | volume gradient (`SLIDER_VOLUME_GRADIENT`) | – |

A knob ring shows one color at a time through this report. The firmware's own rainbow and wave color a knob's
top and bottom differently, but no knob style addresses the ring's LEDs separately.

### Logo (`[5, 3, style, …]`)

| Style | Meaning | Following bytes |
|---|---|---|
| `1` | one color | R, G, B |
| `2` | rainbow | saturation (`-1`), brightness, speed |
| `3` | breath | hue, saturation (`-1`), brightness, speed |

### Brightness

The panel's brightness is applied by the app: colors and the animations' brightness bytes are scaled before they
are written (`ByteWriter`).

## PCPanel RGB

Byte 0 is `2`, byte 1 the mode: `0` per-knob colors (an entry `1, R, G, B` per knob, then one volume-tracking flag
per knob), `1` one color for every knob (`0`, R, G, B, then the volume-tracking flags), `3` rainbow, `4` wave,
`5` breath (the same following bytes as the Mini/Pro animations). A volume-tracking flag makes that knob's
brightness follow its position.

## Values the app does not send

Tested by hand on a Pro with the app stopped, one report at a time, each step followed by a check that knob and
slider input still arrived:

- **Knob style `1` with a second color** in the slot's spare bytes: shows the first color only.
- **Knob style `3`** (with two colors): the report is not applied; the panel keeps its previous frame and input
  keeps working.
- **Slider style `2`** (with two colors): a top/bottom gradient like style `1`, whose brightness scales with the
  slider's position, per slider and done by the firmware. With the same color twice it is a slider whose brightness
  follows its position, the slider counterpart of the knobs' black-to-color volume gradient that whole-panel
  lighting uses for its follow-volume option (`SoftwareAnimation.solid`).

The firmware ignores a style it does not know rather than misreading it. Other unused values (byte 1 above `4`,
slider style `0`/`4+`, label styles other than `1`) are untested, as is everything on the Mini.
