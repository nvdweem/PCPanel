import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { AgentService } from '../../services/agent.service';
import { ConfirmService, IconComponent, SpinnerComponent, ToastService, ToggleComponent } from '../../ui';
import { copyText } from '../../services/copy-text';

/** Settings → Agents (MCP): the switch, the address and key an agent needs, and which agents were let in. Applies at once. */
@Component({
  selector: 'app-agent-settings',
  imports: [DatePipe, IconComponent, SpinnerComponent, ToggleComponent],
  template: `
    @if (agents.state.value(); as s) {
      <div class="pc-card pad stack">
        <div class="row">
          <div class="text">
            <div class="label">Let agents configure PCPanel</div>
            <div class="sub">An AI agent on this computer, such as Claude, can then set up your actions, profiles and lights. You allow each agent the first time it connects, and every change that runs something on this PC.</div>
          </div>
          <pc-toggle [value]="s.enabled" (valueChange)="agents.setEnabled($event)"></pc-toggle>
        </div>
      </div>

      <div class="micro-label section">CONNECT AN AGENT</div>
      <div class="pc-card pad stack">
        <div class="row">
          <div class="text">
            <div class="label">Address</div>
            <div class="sub code">{{ s.address }}</div>
          </div>
          <button class="pc-btn ghost" (click)="copy(s.address)"><pc-icon name="copy" [size]="14"></pc-icon> Copy</button>
        </div>
        <div class="row">
          <div class="text">
            <div class="label">Key</div>
            @if (agents.newKey(); as key) {
              <div class="sub code">{{ key }}</div>
              <div class="sub">Copy it now: it is shown this once. Give it to the agent as a bearer token.</div>
            } @else {
              <div class="sub">{{ s.hasKey ? 'You have a key.' : 'An agent needs a key to connect.' }}
                @if (s.lastUsed) { Last used {{ s.lastUsed | date: 'medium' }}. }
              </div>
            }
          </div>
          @if (agents.newKey(); as key) {
            <button class="pc-btn primary" (click)="copy(key)"><pc-icon name="copy" [size]="14"></pc-icon> Copy</button>
          }
          <button class="pc-btn" [class.primary]="!s.hasKey" (click)="makeKey(s.hasKey)">{{ s.hasKey ? 'New key' : 'Make a key' }}</button>
          <button class="pc-btn ghost danger-text" [disabled]="!s.hasKey" (click)="revoke()">Revoke</button>
        </div>
        <div class="row">
          <div class="text">
            <div class="label">Claude Code</div>
            <div class="sub">Run this in a terminal{{ agents.newKey() ? '' : ', with your key in it' }}, then start Claude Code.</div>
            <div class="sub code">{{ command() }}</div>
          </div>
          <button class="pc-btn ghost" (click)="copy(command())"><pc-icon name="copy" [size]="14"></pc-icon> Copy</button>
        </div>
      </div>

      <div class="micro-label section">AGENTS YOU ALLOWED</div>
      <div class="pc-card pad stack">
        @for (agent of s.agents; track agent) {
          <div class="row">
            <div class="text label">{{ agent }}</div>
            <button class="pc-btn ghost danger-text" (click)="agents.remove(agent)">Remove</button>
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
    .pc-btn { flex: none; }
    .danger-text { color: var(--err-text); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AgentSettingsComponent {
  readonly agents = inject(AgentService);
  private readonly confirm = inject(ConfirmService);
  private readonly toast = inject(ToastService);

  readonly command = computed(() => `claude mcp add --transport http pcpanel ${this.agents.state.value()?.address} --header "Authorization: Bearer ${this.agents.newKey() ?? 'YOUR_KEY'}"`);

  async makeKey(replaces: boolean): Promise<void> {
    if (replaces && !await this.confirm.ask({
      title: 'Make a new key?', message: 'The key you have stops working, and you allow each agent again when it connects with the new one.', ok: 'Make a new key',
    })) return;
    await this.agents.makeKey();
  }

  async revoke(): Promise<void> {
    if (await this.confirm.ask({ title: 'Revoke the key?', message: 'No agent can connect until you make a new one.', ok: 'Revoke', danger: true })) {
      await this.agents.revokeKey();
    }
  }

  copy(text: string): void {
    copyText(text).then(() => this.toast.show('Copied'), () => this.toast.show('Could not copy', { kind: 'error' }));
  }
}
