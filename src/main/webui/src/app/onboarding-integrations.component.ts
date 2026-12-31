import { ChangeDetectionStrategy, Component, computed, inject, input, OnDestroy, output, signal } from '@angular/core';
import { Router } from '@angular/router';
import { IntegrationDataService } from './features/commands/integration-data.service';
import { IntegrationId, IntegrationSetupService, IntegrationState } from './services/integration-setup.service';
import { IconComponent, SpinnerComponent, StatusDotComponent, ToggleComponent } from './ui';

/**
 * The integrations in the welcome and update dialogs: a switch for each one whose app is installed on this
 * computer, and the others by name, opening their settings.
 */
@Component({
  selector: 'app-onboarding-integrations',
  standalone: true,
  imports: [IconComponent, SpinnerComponent, StatusDotComponent, ToggleComponent],
  template: `
    @if (setup.known()) {
      @if (looking()) {
        <div class="looking"><pc-spinner [size]="13" [thickness]="2"></pc-spinner> Looking for apps PCPanel works with…</div>
      } @else if (found().length) {
        <div class="heading">You have these apps, and PCPanel can control them</div>
        <div class="found">
          @for (i of found(); track i.id) {
            <div class="app" [class.on]="i.on">
              @if (i.installed?.icon; as icon) { <img class="app-icon" [src]="icon" alt=""> }
              @else { <span class="app-icon none"><pc-icon name="plug" [size]="16"></pc-icon></span> }
              <div class="app-text">
                <div class="app-name">{{ i.name }}
                  @if (i.on) { <span class="state"><pc-status-dot [kind]="i.connected ? 'ok' : 'idle'" [size]="6"></pc-status-dot> {{ i.connected ? 'connected' : 'not connected' }}</span> }
                </div>
                <div class="app-sub">
                  @if (failed().has(i.id)) { <span class="failed">Could not save this. Try again.</span> } @else { {{ i.hint ?? i.brings }} }
                  @if (i.setup) { <button type="button" class="set-up" (click)="open(i.id)">Set up</button> }
                </div>
              </div>
              <pc-toggle [value]="i.on" [attr.aria-label]="i.name" (valueChange)="toggle(i, $event)"></pc-toggle>
            </div>
          }
        </div>
      }
      @if (!looking()) {
        <div class="others">
          @for (group of others(); track group.label) {
            <span class="others-label">{{ group.label }}</span>
            <div class="chips">
              @for (i of group.items; track i.id) {
                <button type="button" class="other" [class.on]="i.on" (click)="open(i.id)"
                        [title]="(i.on ? (i.connected ? 'Connected. ' : 'Not connected. ') : '') + 'Open the ' + i.name + ' settings'">
                  @if (i.on) { <pc-status-dot [kind]="i.connected ? 'ok' : 'idle'" [size]="6"></pc-status-dot> }
                  {{ i.name }}
                </button>
              }
            </div>
          }
        </div>
      }
    }
  `,
  styles: [`
    :host { display: flex; flex-direction: column; gap: 10px; }
    .looking { display: flex; align-items: center; gap: 9px; font-size: 12px; color: var(--text-2); padding: 8px 0; }
    .heading { font-size: 14px; font-weight: 500; color: var(--text-1); }
    .found { display: flex; flex-direction: column; gap: 6px; }
    .app { display: flex; align-items: center; gap: 12px; padding: 10px 13px; background: var(--panel); border: 1px solid var(--line); border-radius: var(--r-md); }
    .app.on { border-color: var(--line-2); }
    .app-icon { width: 26px; height: 26px; flex: none; object-fit: contain; }
    .app-icon.none { display: inline-flex; align-items: center; justify-content: center; color: var(--text-3); }
    .app-text { flex: 1; min-width: 0; }
    .app-name { display: flex; align-items: center; gap: 9px; font-size: 13px; font-weight: 500; color: var(--text-1); }
    .state { display: inline-flex; align-items: center; gap: 5px; font-size: 11px; font-weight: 400; color: var(--text-3); }
    .app-sub { font-size: 11.5px; color: var(--text-3); line-height: 1.5; margin-top: 2px; }
    .app.on .app-sub { color: var(--text-2); }
    .set-up { background: none; border: 0; padding: 0; font: inherit; color: var(--accent-fg); cursor: pointer; }
    .set-up:hover { text-decoration: underline; }
    .others { display: grid; grid-template-columns: max-content 1fr; gap: 12px 14px; }
    .chips { display: flex; flex-wrap: wrap; gap: 6px; }
    .others-label { font-size: 11.5px; color: var(--text-3); line-height: 25px; }
    .other { display: inline-flex; align-items: center; gap: 7px; height: 25px; background: transparent; border: 1px solid var(--line); border-radius: var(--r-md); padding: 0 10px; font: inherit; font-size: 11.5px; color: var(--text-2); cursor: pointer; }
    .other.on { background: var(--panel); color: var(--text-1); }
    .other:hover { color: var(--text-1); border-color: var(--text-3); }
    .failed { color: var(--err-text); }
  `],
  host: { '(window:focus)': 'recheckStreamDeck()' },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class OnboardingIntegrationsComponent implements OnDestroy {
  readonly setup = inject(IntegrationSetupService);
  private readonly data = inject(IntegrationDataService);
  private readonly router = inject(Router);

  /** Gives a switch only to what is not on yet; what already is stays among the others. */
  readonly onlyNew = input(false);
  /** An integration's settings were opened. */
  readonly leave = output<void>();

  /** Switched here, so its row stays where it is. */
  private readonly touched = signal<ReadonlySet<IntegrationId>>(new Set());

  readonly failed = signal<ReadonlySet<IntegrationId>>(new Set());

  readonly looking = computed(() => ['idle', 'loading'].includes(this.data.installedApps.status()));
  readonly found = computed(() => this.setup.all().filter(i => i.installed && (!this.onlyNew() || !i.on || this.touched().has(i.id))));
  readonly others = computed(() => {
    const rest = this.setup.all().filter(i => !this.found().some(f => f.id === i.id));
    return [
      { label: 'Already on', items: rest.filter(i => i.on) },
      { label: this.found().length ? 'Also works with' : 'Works with', items: rest.filter(i => !i.on) },
    ].filter(group => group.items.length);
  });

  /** Stream Deck only tells whether it is there when asked. */
  private readonly recheckTimer = setInterval(() => this.recheckStreamDeck(), 5_000);

  constructor() {
    this.data.wantInstalledApps();
  }

  ngOnDestroy(): void { clearInterval(this.recheckTimer); }

  recheckStreamDeck(): void {
    const deck = this.setup.all().find(i => i.id === 'streamdeck');
    if (deck?.on && !deck.connected && !document.hidden) this.data.refreshStreamDeck();
  }

  async toggle(i: IntegrationState, on: boolean): Promise<void> {
    this.touched.update(ids => new Set(ids).add(i.id));
    const saved = await this.setup.setOn(i.id, on);
    this.failed.update(ids => new Set(saved ? [...ids].filter(id => id !== i.id) : [...ids, i.id]));
  }

  open(id: IntegrationId): void {
    this.leave.emit();
    this.router.navigate(['/settings', id]);
  }
}
