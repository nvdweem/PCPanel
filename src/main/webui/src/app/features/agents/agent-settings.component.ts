import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { AgentAppDto } from '../../models/generated/backend.types';
import { AgentService } from '../../services/agent.service';
import { IconComponent, SpinnerComponent, ToastService, ToggleComponent } from '../../ui';
import { copyText } from '../../services/copy-text';

/**
 * Settings → Agents (MCP): the switch, saved with the page's Save button, the agents PCPanel can connect to with a click,
 * and the agents the user let in, both applied at once.
 */
@Component({
  selector: 'app-agent-settings',
  imports: [DatePipe, IconComponent, SpinnerComponent, ToggleComponent],
  template: `
    @if (agents.state.value(); as s) {
      <div class="pc-card pad stack">
        <div class="row">
          <div class="text">
            <div class="label">Let agents configure PCPanel</div>
            <div class="sub">An AI agent on this computer, such as Claude, can then set up your actions, profiles, lights and MIDI templates. You allow each agent the first time it connects, and everything that runs something on this PC.</div>
          </div>
          <pc-toggle [value]="agents.enabled()" (valueChange)="agents.edit.set($event)"></pc-toggle>
        </div>
      </div>

      <div class="micro-label section">CONNECT AN AGENT</div>
      <div class="pc-card pad stack">
        @for (app of agents.apps.value() ?? []; track app.id) {
          <div class="row">
            <div class="text">
              <div class="label">{{ app.name }}</div>
              <div class="sub">{{ describe(app) }}</div>
            </div>
            @if (app.connected) {
              <button class="pc-btn ghost" (click)="agents.disconnectApp(app)">Remove</button>
            } @else {
              <button class="pc-btn" [disabled]="!s.enabled || !app.found" (click)="agents.connectApp(app)">Connect</button>
            }
          </div>
        }
        <div class="row">
          <div class="text">
            <div class="label">Another agent</div>
            <div class="sub">Add this address as an HTTP MCP server. The agent then opens a page where you allow it.</div>
            <div class="sub code">{{ s.address }}</div>
          </div>
          <button class="pc-btn ghost" (click)="copy(s.address)"><pc-icon name="copy" [size]="14"></pc-icon> Copy</button>
        </div>
      </div>

      <div class="micro-label section">AGENTS YOU ALLOWED</div>
      <div class="pc-card pad stack">
        @for (agent of s.agents; track agent.id) {
          <div class="row">
            <div class="text">
              <div class="label">{{ agent.name }}</div>
              <div class="sub">Allowed {{ agent.since | date: 'medium' }}@if (agent.lastUsed) {, last used {{ agent.lastUsed | date: 'medium' }}}</div>
            </div>
            <label class="runs">Run actions <pc-toggle size="sm" title="Let it run actions right away, such as setting a volume" [attr.aria-label]="'Let ' + agent.name + ' run actions'"
              [value]="agent.runActions" (valueChange)="agents.setPermissions(agent.id, { runActions: $event, readValues: agent.readValues })"></pc-toggle></label>
            <label class="runs">See live values <pc-toggle size="sm" title="Let it see what is going on, such as what plays, which app you use and who is on Discord" [attr.aria-label]="'Let ' + agent.name + ' see live values'"
              [value]="agent.readValues" (valueChange)="agents.setPermissions(agent.id, { runActions: agent.runActions, readValues: $event })"></pc-toggle></label>
            <button class="pc-btn ghost danger-text" (click)="agents.remove(agent.id)">Remove</button>
          </div>
        } @empty {
          <div class="sub">None yet. PCPanel asks you when one connects.</div>
        }
      </div>
    } @else {
      <pc-spinner [size]="20"></pc-spinner>
    }
  `,
  styles: [`
    .stack { display: flex; flex-direction: column; gap: 14px; margin-bottom: 18px; }
    .section { display: block; margin: 0 0 12px; }
    .row { display: flex; align-items: center; gap: 12px; }
    .text { flex: 1; min-width: 0; }
    .label { font-size: 13.5px; color: var(--text-soft); overflow-wrap: anywhere; }
    .sub { font-size: 11px; color: var(--text-3); margin-top: 2px; }
    .code { font-family: var(--font-mono); font-size: 12px; color: var(--text-2); user-select: all; overflow-wrap: anywhere; }
    .runs { flex: none; display: inline-flex; align-items: center; gap: 8px; font-size: 12px; color: var(--text-2); }
    .pc-btn { flex: none; }
    .danger-text { color: var(--err-text); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AgentSettingsComponent {
  readonly agents = inject(AgentService);
  private readonly toast = inject(ToastService);

  constructor() {
    this.agents.apps.reload(); // an agent installed or changed since the page was last open
  }

  describe(app: AgentAppDto): string {
    if (app.connected) return app.signIn;
    return app.found ? `Adds PCPanel to ${app.file}` : 'Not found on this computer';
  }

  copy(text: string): void {
    copyText(text).then(() => this.toast.show('Copied'), () => this.toast.show('Could not copy', { kind: 'error' }));
  }
}
