import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal } from '@angular/core';
import { OverlayModule } from '@angular/cdk/overlay';
import { catchError, EMPTY, exhaustMap, filter, timer } from 'rxjs';
import { AppPickerComponent, IconComponent, PickerItem } from '../../ui';
import { IntegrationDataService } from './integration-data.service';

/** How often the dots are brought up to date; the backend looks as often. */
const RUNNING_MS = 3000;

/** A choice of one or more apps, running or installed: a chip for each, with a dot that is lit while it runs, and a list to add them from. */
@Component({
  selector: 'pc-app-chips',
  standalone: true,
  imports: [OverlayModule, AppPickerComponent, IconComponent],
  template: `
    <div class="chips">
      @for (app of value(); track app) {
        <span class="pc-chip"><span class="dot" [class.on]="isRunning(app)" role="img" [attr.title]="stateOf(app)" [attr.aria-label]="stateOf(app)"></span>{{ labelOf(app) }}<button type="button" class="x" [attr.aria-label]="'Remove ' + labelOf(app)" (click)="remove(app)"><pc-icon name="x" [size]="11" [strokeWidth]="2.5"></pc-icon></button></span>
      }
      <button type="button" class="pc-chip dashed" cdkOverlayOrigin #add="cdkOverlayOrigin" (click)="show()"><pc-icon name="plus" [size]="12"></pc-icon> add app</button>
      <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="add" [cdkConnectedOverlayOpen]="open()"
                   [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                   [cdkConnectedOverlayWidth]="300" [cdkConnectedOverlayOffsetY]="6" (backdropClick)="open.set(false)" (detach)="open.set(false)">
        <pc-app-picker [items]="listed()" [multi]="true" [allowCustom]="true" placeholder="Search apps, or type a name" [value]="value()" (valueChange)="valueChange.emit($event)"></pc-app-picker>
      </ng-template>
    </div>
  `,
  styles: [`
    .chips { display: flex; flex-wrap: wrap; gap: 7px; }
    .dot { flex: none; width: 8px; height: 8px; border-radius: 50%; box-sizing: border-box; border: 1.5px solid var(--text-3); }
    .dot.on { border-color: var(--accent-fg); background: var(--accent); box-shadow: 0 0 6px var(--accent); }
    .x { display: inline-flex; padding: 0; border: none; background: transparent; color: inherit; cursor: pointer; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AppChipsComponent {
  private readonly data = inject(IntegrationDataService);

  readonly value = input.required<string[]>();
  /** The apps to choose from; without them all that run or are installed, by program. */
  readonly items = input<PickerItem[] | null>(null);
  readonly valueChange = output<string[]>();
  readonly open = signal(false);
  readonly listed = computed(() => this.items() ?? this.data.runnableApps());

  private readonly http = inject(HttpClient);
  /** The chosen apps that run, lower case; null while that isn't known. */
  private readonly running = signal<Set<string> | null>(null);
  private readonly chosen = computed(() => this.value().join('\n'));

  constructor() {
    this.data.wantInstalledApps();
    effect(onCleanup => {
      if (!this.chosen()) return;
      const apps = this.chosen().split('\n');
      const asked = timer(0, RUNNING_MS).pipe(
        filter(n => n === 0 || !document.hidden),
        exhaustMap(() => this.http.post<string[]>('/api/apps/running', apps).pipe(catchError(() => EMPTY))),
      ).subscribe(on => this.running.set(new Set(on.map(a => a.toLowerCase()))));
      onCleanup(() => asked.unsubscribe());
    });
  }

  isRunning(app: string): boolean { return !!this.running()?.has(app.toLowerCase()); }
  stateOf(app: string): string | null { return this.running() ? this.isRunning(app) ? 'Running' : 'Not running' : null; }

  show(): void {
    this.open.set(true);
    this.data.refreshKnownApps();
  }

  labelOf(app: string): string {
    return (this.listed().find(i => i.key.toLowerCase() === app.toLowerCase())?.label ?? app).replace(/\.exe$/i, '');
  }

  remove(app: string): void { this.valueChange.emit(this.value().filter(a => a !== app)); }
}
