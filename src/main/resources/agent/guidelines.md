# Making a good setup

## Layout

- A volume sounds most even on the logarithmic curve (curve in set_control_settings); a control without one is straight.
- When a control's actions or banks need different curves, give an action its own with curve in its dialParams (linear for a straight one); it goes in place of the control's. An action that sends a value can also shape it with formula, where x comes after the curve.
- zeroWhenMuted in set_output puts a motor fader at 0 while its volume is muted, so a mute shows on the fader itself.
- A motor fader on the volume of the focused app moves at every switch of window. An encoder, or a slider without a motor, doesn't.
- For one fader with several uses, give banks of the same names to the fader and what belongs to it, such as its mute and the jog wheel: they switch together.
- A knob or slider sets its position as soon as it is touched: at 0% it silences the app or switches the lamp off.
- A dial on a Home Assistant lamp needs readEntity (and readAttribute brightness_pct) to know how bright the lamp is: a motor fader, ring and {{ percent }} then follow it, and steps go on from there. Its min and max are then 0 and 100, with brightness_pct: {{ value }} in the action.

## Lights and texts

- A light has a list of conditions; the first that is so decides it, and without one a button's light follows its press action, for an action with a state (lights in describe_action). For another action it depends on the device; get_state says why a light is on or off.
- The light of a Home Assistant action follows its readEntity, which also differs per bank; a toggle of one entity follows that entity by itself. For anything else use a condition, such as {{ ha.entity.get('light.desk').percent > 50 }}: .on is whether it is on, .state is the entity's state, .percent its brightness, volume or position, .attribute.<name> an attribute, .name its name.
- A color light of a PCPanel has a condition of its own, *Is muted*, whose color is muteOverrideColor in set_lighting. Other conditions on color lights, and those that count on every profile, are the user's to add on the control page.
- A condition can also use banks, mutes, playing media, the focused app, running apps, sensors, the time and more: list_choices templateVariables. A value that isn't there reads as no. {{ a || b }}, {{ a == 'x' ? 'true' : 'blink' }} and {{#if a && b}}true{{#else}}blink{{/if}} all work.
- A text left standing as {{ ... }} holds something PCPanel doesn't know; the answer of set_output names it.

## Testing

- get_state shows what the device shows and why, without touching anything. Start there.
- use_control does its actions for real, in the profile and bank in use when you ask. One that runs something on the PC first waits for the user, who can let you do exactly the same again without asking.
- Its answer says what was started, and what Home Assistant or a web address answered. Without such an answer, started means it was sent, not that it worked.
- get_request with waitSeconds waits for the user's answer.

## PCPanel Pro {pcpanel:PCPANEL_PRO}

- The knobs aren't lined up with the sliders, so a mute on a knob doesn't read as belonging to a slider.

## X-Touch One {midi-template:behringer-x-touch-one-mc}

- The fader has a motor.
- The light of a button whose action has no state is on while the button is held; give it a condition to show more.
