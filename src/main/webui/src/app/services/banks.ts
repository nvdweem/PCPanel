import { Bank, Commands, ControlBanks, DeviceSnapshotDto, ProfileSnapshotDto } from '../models/generated/backend.types';

/**
 * The banks of one control and which of them it runs now. A profile has one active bank; a control that lacks it runs its
 * first one meanwhile, and `insteadOf` then names the active bank.
 */
export interface BanksVM { names: string[]; active: number; insteadOf: string | null; }

/** A slot's name in a profile and in a bank: both hold each slot under the same one. */
export type SlotData = 'dialData' | 'buttonData' | 'dblButtonData' | 'holdButtonData' | 'releaseButtonData';

/** The names of a control's banks, its own actions first; empty without banks (as the backend's ProfileBanks.names). */
export function bankNames(banks: ControlBanks | null | undefined): string[] {
  if (!banks?.firstName?.trim() && !banks?.banks?.length) return [];
  return [banks.firstName, ...(banks.banks ?? []).map(b => b.name)].map((n, i) => n?.trim() || `Bank ${i + 1}`);
}

/** Which of a control's banks the bank named `active` is: 0, its first one, when it lacks that bank. */
export function activeBankIndex(banks: ControlBanks | null | undefined, active: string | null | undefined): number {
  return active ? Math.max(0, bankNames(banks).findIndex(n => n.toLowerCase() === active.toLowerCase())) : 0;
}

/** The device's active bank: the one it reports, else (not connected) the first of its profile. */
export function activeBankName(s: DeviceSnapshotDto | null | undefined): string | null {
  return s?.activeBank ?? s?.currentProfileSnapshot?.bankOrder?.[0] ?? s?.baseLayerSnapshot?.bankOrder?.[0] ?? null;
}

/**
 * The banks of the device's profile in the order next and previous go through them: the profile's own, then those only the
 * base layer has, each in the order of the profile that holds them.
 */
export function bankOrders(s: DeviceSnapshotDto | null | undefined): { profile: string; base: boolean; names: string[] }[] {
  const own = s?.currentProfileSnapshot;
  const base = s?.baseLayerSnapshot;
  const orders = own ? [{ profile: own.name, base: false, names: own.bankOrder ?? [] }] : [];
  if (base && base.name !== own?.name) {
    const has = new Set((own?.bankOrder ?? []).map(n => n.toLowerCase()));
    orders.push({ profile: base.name, base: true, names: (base.bankOrder ?? []).filter(n => !has.has(n.toLowerCase())) });
  }
  return orders.filter(o => o.names.length);
}

/** The active bank's name when a control with the banks `names` lacks it, else null. */
export function missingBank(names: string[], active: string | null): string | null {
  return active && names.length && !names.some(n => n.toLowerCase() === active.toLowerCase()) ? active : null;
}

/** The banks of control `index`: the active profile's, else the base layer's; null without any. */
export function controlBanks(s: DeviceSnapshotDto | null | undefined, index: number): BanksVM | null {
  const own = s?.currentProfileSnapshot?.banks?.[index];
  const banks = bankNames(own).length ? own : s?.baseLayerSnapshot?.banks?.[index];
  const names = bankNames(banks);
  return names.length ? { names, active: activeBankIndex(banks, s?.activeBank), insteadOf: missingBank(names, activeBankName(s)) } : null;
}

/** What a control's slot runs in a profile while its bank named `active` is the active one. */
export function slotCommands(profile: ProfileSnapshotDto | null | undefined, index: number, slot: SlotData, active: string | null | undefined): Commands | undefined {
  const banks = profile?.banks?.[index];
  const at = activeBankIndex(banks, active);
  return (at > 0 ? banks!.banks[at - 1][slot] : profile?.[slot]?.[index]) ?? undefined;
}

/** "Banks: Game (active), Chat", or "Banks: Game, Chat · runs Game while Light is active", for a tooltip. */
export function banksText(banks: BanksVM): string {
  if (banks.insteadOf) return `Banks: ${banks.names.join(', ')} · runs ${banks.names[banks.active]} while ${banks.insteadOf} is active`;
  return 'Banks: ' + banks.names.map((n, i) => i === banks.active ? `${n} (active)` : n).join(', ');
}
