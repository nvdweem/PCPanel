import { Injectable, computed, inject } from '@angular/core';
import { IntegrationDataService } from '../../features/commands/integration-data.service';
import { Commands, DeviceSnapshotDto } from '../../models/generated/backend.types';
import { slotCommands, SlotData } from '../../services/banks';
import { allLabels, overlayIconImageSrc, processNameOf, shortLabel } from './device-visual.util';

/** The Wave Link channel id a command acts on (so its Elgato icon can be looked up), or undefined. */
function wlChannelIdOf(cmd: Record<string, any>): string | undefined {
  switch (cmd['_type']?.split('.').pop() ?? '') {
    case 'CommandWaveLinkChannelEffect': return cmd['channelId'];
    case 'CommandWaveLinkAddFocusToChannel': return cmd['id'];
    case 'CommandWaveLinkChangeLevel':
    case 'CommandWaveLinkChangeMute':
      return cmd['commandType'] === 'Channel' || cmd['commandType'] === 'Mix' ? cmd['id1'] : undefined;
    default: return undefined;
  }
}

/** The Wave Link mix a command controls as a whole (its master level/mute), or undefined. */
function wlMixIdOf(cmd: Record<string, any>): string | undefined {
  const type = cmd['_type']?.split('.').pop() ?? '';
  const isChange = type === 'CommandWaveLinkChangeLevel' || type === 'CommandWaveLinkChangeMute';
  return isChange && cmd['commandType'] === 'MixMaster' ? cmd['id1'] : undefined;
}

/**
 * One assignment chip. `tag` marks a slot other than the turn (P = single press, PP = double press, H = hold,
 * R = release); the turn chip has no tag but may carry the controlled app's icon. `baseLayer` marks a fallback from the
 * base-layer profile, drawn apart and edited there. `label` is the slot's first action, `more` how many follow it, and
 * `all` names every one of them, for the tooltip.
 */
export interface ChipVM { tag?: string; icon?: string; label: string; more: number; all: string; slot?: 'press' | 'dblpress'; baseLayer?: boolean; }

/** The chips a control's actions show as: the same on a PCPanel's drawing and in a template device's list. */
@Injectable({ providedIn: 'root' })
export class AssignmentChipsService {
  private readonly integrations = inject(IntegrationDataService);

  private readonly processIconMap = computed(() => {
    const m = new Map<string, string>();
    for (const p of this.integrations.processes.value() ?? []) {
      if (p.name && p.icon) m.set(p.name.toLowerCase(), p.icon);
    }
    return m;
  });

  /** App icon for a process / overlay-icon name, if one is known. */
  private appIcon(name: string | undefined): string | undefined {
    return name ? this.processIconMap().get(name.toLowerCase()) : undefined;
  }

  /** The per-control overlay-icon override as an <img> src: an image value (data-URI / URL / asset path /
   *  local file) is shown as that image; a process name resolves to its app icon. */
  overlayIconSrc(overlay: string | undefined): string | undefined {
    return overlayIconImageSrc(overlay) ?? this.appIcon(overlay);
  }

  /** Best icon for a slot's command, mirroring the Windows overlay: the controlled app's icon
   *  for a process command, or the Elgato channel image for Wave Link. Returns undefined for
   *  commands with no stable icon (e.g. focus-volume, whose icon tracks the live focused app
   *  and so is deliberately left blank in this static preview). */
  private commandIcon(cmds: Commands | null | undefined): string | undefined {
    const cmd = cmds?.commands?.[0] as Record<string, any> | undefined;
    if (!cmd) return undefined;
    const appIc = this.appIcon(processNameOf(cmds));
    if (appIc) return appIc;
    const mixId = wlMixIdOf(cmd);
    if (mixId) return this.integrations.wlMixes().find(m => m.id === mixId)?.image || undefined;
    const channelId = wlChannelIdOf(cmd);
    if (channelId) return this.integrations.wlChannels().find(c => c.id === channelId)?.image || undefined;
    return undefined;
  }

  /** One slot's chip: the active profile's command, or — when the active profile leaves the slot
   *  blank — the base-layer fallback (flagged so it renders distinctly and edits the base layer).
   *  Each carries the icon the overlay would show (per-control overlay-icon override wins). */
  slotChip(active: Commands | undefined, base: Commands | undefined,
           opts: { tag?: string; slot?: 'press' | 'dblpress'; activeOverlay?: string; baseOverlay?: string }): ChipVM | null {
    const data = this.integrations;
    const rest = (cmds: Commands | undefined) => ({ more: (cmds?.commands?.length ?? 1) - 1, all: allLabels(cmds, data) });
    const activeLabel = shortLabel(active, data);
    if (activeLabel) {
      return { tag: opts.tag, label: activeLabel, ...rest(active), icon: opts.activeOverlay ?? this.commandIcon(active), slot: opts.slot };
    }
    const baseLabel = shortLabel(base, data);
    if (baseLabel) {
      return { tag: opts.tag, label: baseLabel, ...rest(base), icon: opts.baseOverlay ?? this.commandIcon(base), slot: opts.slot, baseLayer: true };
    }
    return null;
  }

  /**
   * Every chip of control `index`: its turn, then single press, double press and, with `holdAndRelease`, hold and
   * release, each shown when the active profile or the base layer has actions there in the bank that runs now.
   */
  controlChips(s: DeviceSnapshotDto | undefined | null, index: number, holdAndRelease = false): ChipVM[] {
    const prof = s?.currentProfileSnapshot;
    const base = s?.baseLayerSnapshot;
    const key = String(index);
    const activeOverlay = this.overlayIconSrc(prof?.knobSettings?.[key]?.overlayIcon);
    const baseOverlay = this.overlayIconSrc(base?.knobSettings?.[key]?.overlayIcon);
    const out: ChipVM[] = [];
    const push = (data: SlotData, tag?: string, slot?: 'press' | 'dblpress') => {
      const chip = this.slotChip(slotCommands(prof, index, data, s?.activeBank), slotCommands(base, index, data, s?.activeBank), { tag, slot, activeOverlay, baseOverlay });
      if (chip) out.push(chip);
    };
    push('dialData');
    push('buttonData', 'P', 'press');
    push('dblButtonData', 'PP', 'dblpress');
    if (holdAndRelease) {
      push('holdButtonData', 'H');
      push('releaseButtonData', 'R');
    }
    return out;
  }
}
