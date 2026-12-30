import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { OverlayModule } from '@angular/cdk/overlay';
import { AppPickerComponent, IconComponent, PickerItem } from '../../ui';
import { IntegrationDataService } from './integration-data.service';

/** A choice of one or more apps, running or installed: a chip for each, and a list to add them from. */
@Component({
  selector: 'pc-app-chips',
  standalone: true,
  imports: [OverlayModule, AppPickerComponent, IconComponent],
  template: `
    <div class="chips">
      @for (app of value(); track app) {
        <span class="pc-chip">{{ labelOf(app) }}<button type="button" class="x" [attr.aria-label]="'Remove ' + labelOf(app)" (click)="remove(app)"><pc-icon name="x" [size]="11" [strokeWidth]="2.5"></pc-icon></button></span>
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
  readonly listed = computed(() => this.items() ?? this.data.knownApps());

  constructor() { this.data.wantInstalledApps(); }

  show(): void {
    this.open.set(true);
    this.data.refreshKnownApps();
  }

  labelOf(app: string): string {
    return (this.listed().find(i => i.key.toLowerCase() === app.toLowerCase())?.label ?? app).replace(/\.exe$/i, '');
  }

  remove(app: string): void { this.valueChange.emit(this.value().filter(a => a !== app)); }
}
