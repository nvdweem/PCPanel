# Screenshots

Images used by the top-level [`README.md`](../../README.md), the website and the Linux app stores. Each shows one
device and little around it.

| File | Shows | Used |
|------|-------|------|
| `main-window.png` | The start page: a PCPanel Pro, with two MIDI controllers in the device list (1000×860, 1.5× pixels). | README, near the top; website; app stores. |
| `bind-control.png` | A PCPanel Pro knob's control page on Actions, its app volume action opened (1470×900). | README, "What it does"; app stores. |
| `bind-control-panel.png` | `bind-control`'s Actions panel alone (1180 px window, 2× pixels). | The website, as a small preview. |
| `lighting.png` | A PCPanel Pro slider's control page on Color, with its light modes listed (1470×900). | README, "What it does"; app stores. |
| `x-touch-one.png` | The drawing of an X-TOUCH ONE alone, from the start page (2× pixels). | README, "Supported controllers"; app stores. |
| `action-list.png` | The list behind *add action* alone, for a press of a knob (1180×1000 window, 2× pixels). | The website, as a small preview. |
| `template-builder.png` | The canvas of the template builder, with a made-up controller of four channels. | README, "Supported controllers". |
| `social-preview.png` | 1280×640: the website's headline beside its drawing of two controllers. | The website's link preview, and GitHub's (*Settings → Social preview*, uploaded by hand). |

## Recapturing

Capture from the web UI of a dev instance with demo profiles and a data dir of its own, so your configuration stays
out of the shots. Give each knob one app, so its label stays short. The shots show no version: set the sidebar
footer's `.ver` text to just `PCPanel Editor` and hide the `.branch-badge`, which only local builds show.

- `main-window`: the start page with the PCPanel Pro picked.
- `bind-control`: click K3, stay on Actions and open its volume action.
- `action-list`: click *add action* on Single press.
- `lighting`: click S2, switch to Color and open the slider's light mode menu.
- `x-touch-one`: its fader at about 60%, and few actions, since each puts a dot on its control.
- `template-builder`: the gear of a MIDI device, *Edit template*.

## Possible future additions

- `hero.png` — a photo of a controller next to the app window, to make the "physical knobs ↔
  on-screen controls" idea immediate.
- An on-screen **volume overlay** shot. The overlay is a native window, so it can't be captured
  from the web UI — it needs a desktop screen grab while turning a knob.
