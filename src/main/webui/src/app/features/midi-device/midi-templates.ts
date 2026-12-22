import { MidiDeviceDto, MidiTemplateInfoDto } from '../../models/generated/backend.types';
import { SelectOption } from '../../ui';

/** The template choice that makes a new, empty template named after the device. */
export const NEW_TEMPLATE = '__new__';

/**
 * The templates a MIDI device can run, as Add a device and Change template list them: a new, empty one first, then those
 * made for the device, then the others.
 */
export function midiTemplateOptions(all: MidiTemplateInfoDto[], device: MidiDeviceDto | undefined, current?: string | null): SelectOption[] {
  const suggested = new Set((device?.suggestions ?? []).map(t => t.id));
  const stored = current ?? device?.templateId;
  const elsewhere = stored && !all.some(t => t.id === stored) ? [{ value: stored, label: stored }] : []; // a template this computer lacks
  return [
    { value: NEW_TEMPLATE, label: 'New template' },
    ...elsewhere,
    ...all.filter(t => suggested.has(t.id)).map(t => ({ value: t.id, label: t.name, badge: 'MATCH' })),
    ...all.filter(t => !suggested.has(t.id)).map(t => ({ value: t.id, label: t.name, hint: t.builtIn ? undefined : 'yours' })),
  ];
}
