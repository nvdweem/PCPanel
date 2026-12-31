import { ShortcutsDto } from '../../models/generated/backend.types';
import { parseCombo } from '../../ui/key-recorder/key-combo';

export interface ShortcutStatusText { text: string; bad: boolean; }

/** What there is to say about how a shortcut stands with the system; null when it just works. */
export function shortcutStatus(states: ShortcutsDto | undefined, id: string, keys: string | null | undefined): ShortcutStatusText | null {
  const state = states?.states.find(s => s.id === id);
  switch (state?.status) {
    case 'ACTIVE': return state.keys ? { text: `Works with ${state.keys}`, bad: false }
      : parseCombo(keys ?? '').key ? null : { text: 'Counts when you let go, or once you hold them for a quarter of a second', bad: false };
    case 'INCOMPLETE': return !keys ? null
      : { text: parseCombo(keys).key ? 'Add Ctrl, Alt or Win to a key you also type with' : 'Add another key, or one more of Ctrl, Shift, Alt and Win', bad: true };
    case 'NEEDS_KEY': return { text: `Add another key: ${states?.desktop} asks for one`, bad: true };
    case 'DUPLICATE': return { text: 'Another shortcut here has these keys', bad: true };
    case 'TAKEN': return { text: 'Another app uses these keys', bad: true };
    case 'NOT_ALLOWED': return { text: 'Not allowed yet', bad: true };
    case 'NO_KEY': return { text: `Choose its keys in the settings of ${states?.desktop}`, bad: true };
    case 'UNAVAILABLE': return { text: 'This shortcut could not be set', bad: true };
    default: return null;
  }
}
