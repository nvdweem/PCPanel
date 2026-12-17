# Screenshots

Images used by the top-level [`README.md`](../../README.md). `main-window` is captured at a 960×860
viewport so the device fills it; the others at 1470×900.

| File | Shows | Used in README |
|------|-------|----------------|
| `main-window.png` | The start page: the device sidebar, the PCPanel Pro with each control's actions and colors, the brightness bar and the profile picker. | Hero image near the top. |
| `bind-control.png` | A knob's control page on Actions: its turn, press and double-press slots, the turn action opened. | "What it does" — binding actions. |
| `lighting.png` | A slider's control page on Color, with its light modes listed. | "What it does" — RGB. |
| `bind-control-panel.png` | `bind-control`'s right-hand Actions panel alone (1180 px window, 2× pixels). | The website, as a small preview. |
| `lighting-panel.png` | `lighting`'s right-hand Color panel alone, light mode menu open (1180 px window, 2× pixels). | The website, as a small preview. |

## Recapturing

Capture from the web UI of a dev instance with a demo profile (one PCPanel Pro, profiles *Gaming*,
*Streaming* and *Work*, recognizable apps on the controls, a different color per control), using a
separate data dir (`PCPANEL_ROOT`) so your own configuration stays out of the shots, and a PCPanel Pro
attached. The shots show no version: set the sidebar footer's `.ver` text to just `PCPanel Editor` and hide
the `.branch-badge`, which only local builds show.

- `main-window`: the start page.
- `bind-control`: click K3, stay on Actions and open the turn slot's action.
- `lighting`: click S2, switch to Color and open the slider's light mode menu.

## Possible future additions

- `hero.png` — a photo of the PCPanel hardware next to the app window, to make the "physical knobs ↔
  on-screen controls" idea immediate.
- An on-screen **volume overlay** shot. The overlay is a native window, so it can't be captured
  from the web UI — it needs a desktop screen grab while turning a knob.
