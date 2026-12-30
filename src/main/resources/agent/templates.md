A template is text in which each `{{ ... }}` is replaced by a value: `{{ name }} {{ percent }}%`. A condition is one expression, written without `{{ }}`: `audio.defaultInput.muted`.

- An entry of a list goes by its key: `{{ audio.app.get('spotify.exe').volume }}`. A key of only letters, digits and _ can follow the dot by itself.
- What isn't there (an app that isn't running, an integration that isn't connected) gives nothing, and counts as no.
- In place of an empty value: `{{ media.title ?: 'Nothing plays' }}`
- One of two: `{{ muted ? 'Muted' : name }}`
- Compare with `== != > >= < <=`, and combine with `&& || !` and parentheses: `percent > 50 && !muted`
- Parts of a text: `{{#if muted}}Muted{{#else}}{{ percent }}%{{/if}}`
- Each of a list: `{{#for m in discord.user.values}}{{ m.name }} {{/for}}`
- The time and date your way: `{{ time.pattern.get('EEE d MMM HH:mm') }}`. A display writes a time in its text (`{{ time.clock }}`, `{{ time.clockWithSeconds }}`) the way its MIDI template has it (`timeFormat`): with colons, or at the places of its hours, minutes and seconds with the other text around it.
- A function comes after a value: `{{ name.upper.truncate(8) }}`; a sum is written with spaces: `{{ percent * 2 }}`
- Text of another program, such as Home Assistant's own `{{ ... }}`, stays as it is.
