# A MIDI template

{"name", "description", "author", "match", "layout", "controls", "mackieStrip"}

- match: {"portName": "X-Touch"}: part of the MIDI port's name, so the template is offered for that device.
- layout: {"width", "height", "decorations"}: the size of the drawing in units of your choice; about 200 for the longest side works well. Every rect uses them, from the top left.
- mackieStrip (0-7): only for a device that shows one Mackie Control channel at a time and selects others by itself: the channel it is kept on.

Channels count from 0 (channel 1 on the device is 0), numbers are 0-127. Colors are "#RRGGBB".

## A control

{"id": "fader1", "kind": "fader", "label": "Fader 1", "rect": {"x": 10, "y": 20, "w": 12, "h": 60}, "input": {"type": "cc", "channel": 0, "number": 7}, "outputs": [{"recipe": "sameAsInput"}]}

- id: letters, digits, '.', '_' and '-'. A control's actions belong to its id, so change it only with rename.
- kind: fader, knob (has ends), encoder (turns endlessly), wheel (jog wheel), button, pad, touch (a touch sensor), and what only shows something: display (text), segmentDisplay (digits), led, meter.
- label: what the user calls it. On buttons, pads and touch sensors the drawing shows it.
- rect: {"x", "y", "w", "h", "rotation"}: inside the layout. rotation is in degrees and optional. Keep the device's own proportions.
- input: what it sends (see below). What only shows something has none. Any other control may have none too: it does nothing until it has one, except on a virtual device, which is used with the mouse and needs no messages. A button the device acts on by itself has none.
- push: on a knob, encoder or wheel: what pressing it sends, a note or ccButton.
- pressable: on a knob, encoder or wheel: true when it can be pressed while push doesn't say what that sends.
- outputs: what it can show (see below); leave it out for a control that shows nothing.
- icon: shown on a button instead of its label: <icons>.
- hideLabel: true draws the button without label or icon.
- buttonColor: the control's own color, unlit. lightColor: the color its light has when lit. Of a display they are its background and its text.
- inLight: {"background", "text"}: a display's colors in PCPanel's light theme; give a lighter background with dark text.
- ringLeds (3-32): the LEDs in the ring around a knob, encoder or wheel; 11 without it.
- segments (2-32): a meter's LEDs; 8 without it. A meter wider than it is high fills from left to right, else from the bottom up. follows: the id of the control whose level a meter shows, usually its fader.
- switchesTo, worksIn: only for a device that by itself switches its controls to a second function (Layer A and B). A button that switches to a second function has its own id in switchesTo, one that switches back has "normal". A control that is there in one function only has that id, or "normal", in worksIn; two such controls can share a place.

## Inputs

{"type", "channel", "number", "encoding", "step", "reversed"}

- cc: a control change 0-127: faders, knobs, encoders. cc14: a fine one, with its second half at number + 32.
- pitchBend: a whole channel's pitch bend, as Mackie faders send; its number is 0.
- note: a button, pad or touch sensor. ccButton: a button that sends a control change, on from 64. programChange: a button that selects a program.
- encoding: required for an encoder or wheel, and only there; it tells how the steps are sent. signMagnitude: 1 up, 65 down (Mackie). twosComplement: 1 up, 127 down. binaryOffset: 65 up, 63 down.
- step (1-32): how far one step moves on a scale of 0-255; 4 without it.
- reversed: true when an encoder or wheel works the wrong way round: it swaps up and down of its encoding.

Two controls can't listen to the same message.

## Outputs

{"recipe", ...}. channel and number are those of the input unless you name others.

- sameAsInput: a motor fader or a knob that takes back the message it sends.
- noteLed: a light set by a note; on, off and blink are the velocities for it (127, 0 and 1 without them).
- ccValue: a level as a control change; with on (and off, blink) it is a light instead.
- mackieRing: a Mackie LED ring; number is its control change, 48 for the first.
- mackieMeter: a Mackie meter; number is its channel strip, 0-7.
- ccMeter: a meter of which the device lights one LED at a time through control change number; PCPanel sends the lit ones in turn, so it looks like a bar. ccValue on such a meter lights one LED.
- mackieScribble: a Mackie text display; line 0 or 1, offset is its first character on that line, width how many it has (7), deviceId 20 for most devices.
- mackieTimecode: a Mackie time display; width is its digits.
- timeFormat, on any output of a display: how it writes a time in its text, with HH, mm and ss. "HH:mm:ss" for one with colons; 7-segment digits get a colon only when this has one. On 7-segment digits, spaces around it are digits and give the time a fixed place, with other text to its left and right: "HHmmss   " for a Mackie time display, whose last three digits are frames.
- sysex: pattern is the bytes in hex from F0 to F7, with {text:7} for seven characters of text or {value7} for a level, such as "F0 00 20 32 {text:7} F7". Each further {text:N} takes the next line of the text. {segments:12} is twelve 7-segment digits, a byte per digit with bit 0 for segment a, and {dots:7} a byte with the decimal points of the next seven of them. Only use one from the device's documentation.

A display with several text outputs shows one line on each.

## Decorations

What is printed on the device, drawn under the controls: {"kind": "text", "rect", "text", "color", "size", "align"} with size the letters' height (without it they fill the rect) and align start, center or end; or {"kind": "image", "rect", "image"} with a picture as a data:image/png;base64, URL (or svg+xml, jpeg, webp; at most 96 KB). A picture you get reads as "picture:..."; send that name back to keep it. show_midi_template draws PNG pictures and marks the place of others.

## Working order

get_midi, and copy a template that fits. For a new device: learn_midi for what the controls send, create_midi_template, show_midi_template to check the layout, use_midi_template, then test_midi_output for the outputs, asking the user what happened. After that add_action works with the control ids.
