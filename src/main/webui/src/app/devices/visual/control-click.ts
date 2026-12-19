/** Shared control-click contract emitted by the device renderers
 *  ({@link PcDeviceComponent} / {@link GenericDeviceComponent}) and consumed by
 *  the editor pages. Kept stable so callers are renderer-agnostic. */
export type ControlKind = 'dial' | 'slider' | 'logo' | 'button';

export interface ControlClick {
  kind: ControlKind;
  /** analog index: knob = i, Pro slider = i+5, logo = 0 */
  index: number;
  contextClicked: boolean;
  /** when set, open this slot's tab instead of the default (from a press / double-press chip) */
  slot?: 'press' | 'dblpress';
  /** when set, edit this profile instead of the active one (from a base-layer fallback chip) */
  profile?: string;
  event: Event;
}

/** The `:index` of a control's page route: `logo`, `b<index>` for a standalone button, else the analog index. */
export function controlRouteIndex(e: Pick<ControlClick, 'kind' | 'index'>): string {
  if (e.kind === 'logo') return 'logo';
  return e.kind === 'button' ? `b${e.index}` : `${e.index}`;
}
