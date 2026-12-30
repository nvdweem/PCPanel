# Making a good setup

## Layout

- A volume sounds most even on the logarithmic curve (curve in set_control_settings); a control without one is straight.
- When a control's actions or banks need different curves, give an action its own with curve in its dialParams (linear for a straight one); it goes in place of the control's. An action that sends a value can also shape it with formula, where x comes after the curve.
- zeroWhenMuted in set_output puts a motor fader at 0 while its volume is muted, so a mute shows on the fader itself. With *unmute when the volume changes* on in its action, pushing it up unmutes at once; without it, once it passes the volume.
- A motor fader on the volume of the focused app moves at every switch of window. An encoder, or a slider without a motor, doesn't.
- A knob or slider sets its position as soon as it is touched: at 0% it silences the app or switches the lamp off.
- A dial on a Home Assistant lamp needs readEntity (and readAttribute brightness_pct) to know how bright the lamp is: a motor fader, ring and {{ percent }} then follow it, and steps go on from there. Its min and max are then 0 and 100, with brightness_pct: {{ value }} in the action.

## Banks

- A bank is a further set of actions for one control. For one fader with several uses, give banks of the same names to the fader and what belongs to it, such as its mute and its display: they switch together, with the action profile.select-bank on other buttons.
- A profile has one active bank. A control without that bank does its first bank, so a control that should do nothing in a bank gets it empty, and one that should do the same in every bank gets no banks at all.
- Banks are for one kind of use on different targets: music, browser, game, voice chat. When most controls change what they are for, make a profile. It can leave the rest to the base layer (set_profile_settings baseLayer).
- Every profile has its own active bank, and starts on its first. The banks of the base layer count in the profiles above it too: next and previous go through them all. For a base layer under profiles with banks of their own, use controls without banks.
- For people or other things that come and go, don't make a bank for each. Discord has actions for the member a control has selected: discord.selected-user-volume on the fader, and discord.select-user and discord.selected-user-mute on buttons with control set to that fader. All of them can be in the one Discord bank.
- bank.name is the bank that is active, bank.control the one this control does, which differ while it does its first bank for lack of the active one.

## Lights and texts

- A light, display, ring and meter has a list of conditions and notifications (set_conditions); the top one that is so shows, else its own text, color or level. Give each case a line of its own with a simple text: a display with {{ bank.name }} as its text and a line audio.target.muted showing Muted. One text with every case in it by ?: or {{#if}} is hard for the user to read and change.
- Without a condition that is so, a button's light follows its press action, for an action with a state (lights in describe_action). For another action it depends on the device; get_state says why a light is on or off.
- To turn such a light round (off while muted, on otherwise) or have it blink, first set condition in set_output to what it does otherwise (on, off, blink or pressed; this empties its list), then give it a MUTED line in set_conditions with the effect for while it is so (OFF, STEADY or BLINK).
- The light of a Home Assistant action follows its readEntity, which also differs per bank; a toggle of one entity follows that entity by itself. For anything else use a condition, such as ha.entity.get('light.desk').percent > 50: .on is whether it is on, .state is the entity's state, .percent its brightness, volume or position, .attribute.<name> an attribute, .name its name.
- A color light of a PCPanel has a condition of its own, *Is muted*, whose color is muteOverrideColor in set_lighting; it is the MUTED line in its list. Its conditions only show while lightingMode is CUSTOM, its notifications always.
- set_conditions with everyProfile gives lines that count on every profile, which suits notifications.
- A condition can also use banks, mutes, playing media, the focused app, running apps, who talks on Discord, sensors, the time and more: describe_templates tells all there is, also of what isn't connected now. A value that isn't there reads as no. a || b, a == 'x' && !b and a > 50 all work.
- A text left standing as {{ ... }} holds something PCPanel doesn't know; the answer of set_output names it, and that of set_conditions a mistake in a condition.

## The overlay

- The overlay is the on-screen volume display; its look is the same for every control (get_settings, set_settings). The name and icon it shows for one control are in set_control_settings.
- Try a look with show_overlay and look at the picture before you set it. It shows over any app, so text and bar have to be clear on both the dark and the light background: a background that is nearly solid (F0 as the last two digits) does that.

## Testing

- test_template tries a text or condition before it is on a control: what it gives now, each value in it, and its mistakes.
- get_state shows what the device shows and why, without touching anything. Start there.
- use_control does its actions for real, in the profile and bank in use when you ask. One that runs something on the PC first waits for the user, who can let you do exactly the same again without asking.
- Its answer says what was started, and what Home Assistant or a web address answered. Without such an answer, started means it was sent, not that it worked.
- get_request with waitSeconds waits for the user's answer.

## PCPanel Pro {pcpanel:PCPANEL_PRO}

- The knobs aren't lined up with the sliders, so a mute on a knob doesn't read as belonging to a slider.

## X-Touch One {midi-template:behringer-x-touch-one-mc}

- The fader has a motor.
- The light of a button whose action has no state is on while the button is held; give it a condition to show more.

## X-Touch One in MidiRel mode {midi-template:behringer-x-touch-one-midirel}

- The fader has a motor.
- The light of a button whose action has no state is on while the button is held; give it a condition to show more.
