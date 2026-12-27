import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { AgentRequestDto } from '../../models/generated/backend.types';
import { AgentService } from '../../services/agent.service';
import { AutofocusDirective } from '../../ui/autofocus.directive';
import { ModalComponent } from '../../ui/modal/modal.component';
import { ToggleComponent } from '../../ui/toggle/toggle.component';

/** How long a question shows before its buttons work: a click meant for what was there before doesn't answer it. */
const READ_MS = 800;

/**
 * Asks the user to let an agent in, or to agree to a change that runs things on this PC; mounted once at the app root.
 * It opens by itself, maybe while the user is typing, so no button has the focus and only the buttons answer.
 */
@Component({
  selector: 'app-agent-requests',
  imports: [ModalComponent, AutofocusDirective, ToggleComponent],
  template: `
    @if (request(); as r) {
      <pc-modal [open]="true" [heading]="r.kind === 'connect' ? 'Let this agent in?' : r.kind === 'run' ? 'Run this now?' : 'Allow this change?'" [width]="480">
        <div class="body" tabindex="-1" pcAutofocus>
          @if (r.kind === 'connect') {
            <p><strong class="name">{{ r.agent }}</strong> wants to configure PCPanel: read your setup, and change actions, profiles, lights and MIDI templates.</p>
            <p class="small">Only allow it if you just connected it yourself. What runs something on this PC is asked separately.</p>
            <label class="also"><span>Let it run actions right away too, such as setting a volume or switching a scene</span>
              <pc-toggle [value]="runActions()" (valueChange)="runActions.set($event)"></pc-toggle></label>
            <label class="also"><span>Let it see what is going on too, such as what plays, which app you use and who is on Discord</span>
              <pc-toggle [value]="readValues()" (valueChange)="readValues.set($event)"></pc-toggle></label>
          } @else {
            <p><strong class="name">{{ r.agent }}</strong> wants to: {{ r.summary }}</p>
            <p class="small">{{ r.kind === 'run' ? 'This does the following on this PC:' : 'This control then does the following on this PC:' }}</p>
            <ul class="details">
              @for (detail of r.details; track $index) { <li>{{ detail }}</li> }
            </ul>
            @if (r.kind === 'run') {
              <label class="also"><span>Don't ask again for exactly this until PCPanel closes</span>
                <pc-toggle [value]="again()" (valueChange)="again.set($event)"></pc-toggle></label>
            }
          }
        </div>
        <div class="actions">
          @if (waiting() > 1) { <span class="more">{{ waiting() - 1 }} more after this</span> }
          <button class="pc-btn ghost" [disabled]="busy() || !ready()" (click)="answer(r, false)">Don't allow</button>
          <button class="pc-btn primary" [disabled]="busy() || !ready()" (click)="answer(r, true)">Allow</button>
        </div>
      </pc-modal>
    }
  `,
  styles: [`
    .body { outline: none; }
    p { margin: 6px 0 0; color: var(--text-2); font-size: 13px; line-height: 1.5; overflow-wrap: anywhere; }
    .name { color: var(--text-soft); }
    .small { font-size: 12px; color: var(--text-3); }
    .details {
      margin: 8px 0 0; padding: 10px 12px; list-style: none; max-height: 40vh; overflow: auto;
      background: var(--input-bg, rgba(0,0,0,.25)); border: 1px solid var(--raised-line); border-radius: var(--r-md, 8px);
      font-family: var(--font-mono); font-size: 12px; line-height: 1.5; color: var(--text-soft);
    }
    .details li { white-space: pre-wrap; overflow-wrap: anywhere; }
    .details li + li { margin-top: 8px; padding-top: 8px; border-top: 1px solid var(--raised-line); }
    .also { display: flex; align-items: center; justify-content: space-between; gap: 16px; margin-top: 14px; font-size: 13px; line-height: 1.4; color: var(--text-soft); cursor: pointer; }
    .actions { display: flex; align-items: center; justify-content: flex-end; gap: 8px; margin-top: 18px; }
    .more { margin-right: auto; font-size: 12px; color: var(--text-3); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AgentRequestsComponent {
  private readonly agents = inject(AgentService);
  readonly request = computed(() => this.agents.requests()[0]);
  readonly waiting = computed(() => this.agents.requests().length);
  readonly busy = signal(false);
  readonly ready = signal(false);
  readonly runActions = signal(false);
  readonly readValues = signal(false);
  readonly again = signal(false);
  private readonly showing = computed(() => this.request()?.id);

  constructor() {
    effect(onCleanup => {
      this.showing();
      this.ready.set(false);
      this.runActions.set(false);
      this.readValues.set(false);
      this.again.set(false);
      const timer = setTimeout(() => this.ready.set(true), READ_MS);
      onCleanup(() => clearTimeout(timer));
    });
  }

  async answer(request: AgentRequestDto, allow: boolean): Promise<void> {
    this.busy.set(true);
    try {
      await this.agents.answer(request, allow, this.runActions(), this.readValues(), this.again());
    } finally {
      this.busy.set(false);
    }
  }
}
