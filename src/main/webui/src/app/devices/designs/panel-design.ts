import mini from './pcpanel-mini.json';
import pro from './pcpanel-pro.json';

export interface DesignRect { x: number; y: number; w: number; h: number; }

/** A control on a PCPanel; `labelRect` is where its name is, and how wide it is to click on. */
export interface PanelControl { id: string; kind: 'litKnob' | 'litSlider' | 'litLogo'; label: string; rect: DesignRect; labelRect?: DesignRect; }

/**
 * What a PCPanel looks like: where each control is and how large, in the units of its layout (pixels at zoom 1), as a MIDI
 * template has it. The JSON files are the only place that says so: the overlay's drawing reads them too (`PanelDesign.java`).
 */
export interface PanelDesign { id: string; name: string; layout: { width: number; height: number }; controls: PanelControl[]; }

/** The design of a PCPanel model; the RGB has the Mini's. */
export function panelDesign(deviceKindId: string | undefined): PanelDesign {
  return (deviceKindId === 'PCPANEL_PRO' ? pro : mini) as PanelDesign;
}

/** One control in its row: how far it is from the one before it, and how wide its place is. */
export interface PanelPlace { control: PanelControl; gap: number; width: number; }
export interface PanelRow { gap: number; places: PanelPlace[]; }

/** The controls row by row, each with the space before it, so that what is shown below a control moves the next row down. */
export function panelRows(design: PanelDesign): { rows: PanelRow[]; below: number } {
  const rows: PanelRow[] = [];
  let bottom = 0;
  for (const y of [...new Set(design.controls.map(c => c.rect.y))].sort((a, b) => a - b)) {
    const controls = design.controls.filter(c => c.rect.y === y).sort((a, b) => a.rect.x - b.rect.x);
    const rects = controls.flatMap(c => c.labelRect ? [c.rect, c.labelRect] : [c.rect]);
    let right = 0;
    const places = controls.map(control => {
      const place = control.labelRect ?? control.rect;
      const gap = place.x - right;
      right = place.x + place.w;
      return { control, gap, width: place.w };
    });
    rows.push({ gap: Math.min(...rects.map(r => r.y)) - bottom, places });
    bottom = Math.max(...rects.map(r => r.y + r.h));
  }
  return { rows, below: design.layout.height - bottom };
}

/** The space between a control and its name. */
export function labelGap(control: PanelControl): number {
  const { rect, labelRect } = control;
  if (!labelRect) return 0;
  return labelRect.y > rect.y ? labelRect.y - rect.y - rect.h : rect.y - labelRect.y - labelRect.h;
}
