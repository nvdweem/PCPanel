/** An app target as the backend's AppRef reads it: an executable name, optionally narrowed to one process role as `name|role`. */
const ROLE = /^(.+)\|([a-z][a-z0-9-]*)$/;

/** What Discord's processes play, by role; other apps show the role itself. */
const DISCORD_ROLES: Record<string, string> = { renderer: 'voice', audio: 'app sounds' };

/** Microsoft Teams plays from its WebView2 audio service and from its own process, which only has a session during a call. */
const TEAMS_ROLES = ['audio', 'main'];

/** The roles an app is known to play sound from, so they are offered before it has been heard from each. */
export function knownRoles(app: string): string[] {
  if (/^discord/i.test(app)) return Object.keys(DISCORD_ROLES);
  return /^ms-teams(\.exe)?$/i.test(app) ? TEAMS_ROLES : [];
}

/** The name a role goes by for this app. */
export function roleLabel(app: string, role: string): string {
  return (/^discord/i.test(app) ? DISCORD_ROLES[role] : undefined) ?? role;
}

/** The app a target names, without its role. */
export function appRefName(ref: string): string {
  return ROLE.exec(ref ?? '')?.[1] ?? ref;
}

/** An app target for display: `Discord.exe · voice` for `Discord.exe|renderer`, anything without a role as it is. */
export function appRefLabel(ref: string): string {
  const match = ROLE.exec(ref ?? '');
  return match ? `${match[1]} · ${roleLabel(match[1], match[2])}` : ref;
}
