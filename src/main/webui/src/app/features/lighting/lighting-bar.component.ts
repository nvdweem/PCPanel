import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';
import { IconComponent, PopupFitDirective, SelectComponent } from '../../ui';
import { LightingEditor, MODE_CHIPS } from './lighting-editor.service';
import { VisualizerCardComponent } from './visualizer-card.component';

/**
 * The row above the device on Home and the control page: the music visualizer button on the left and the LIGHTING
 * select on the right, each opening its own popup. What a page puts inside comes after the music button. Edits the page's {@link LightingEditor}.
 */
@Component({
  selector: 'pc-lighting-bar',
  standalone: true,
  imports: [OverlayModule, IconComponent, PopupFitDirective, SelectComponent, VisualizerCardComponent],
  template: `
    @if (editor.config(); as cfg) {
      <div class="bar">
        @if (editor.hasVisualizer()) {
          <button class="pc-icon-btn" title="Music visualizer" aria-label="Music visualizer"
                  [class.accent]="editor.visualizerOn()" [class.open]="vizOpen()"
                  cdkOverlayOrigin #viz="cdkOverlayOrigin" (click)="vizOpen.set(!vizOpen())">
            <pc-icon name="music" [size]="17" [strokeWidth]="1.8"></pc-icon>
          </button>
          <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="viz" [cdkConnectedOverlayOpen]="vizOpen()"
                       [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                       [cdkConnectedOverlayPositions]="leftPositions" [cdkConnectedOverlayWidth]="420"
                       (backdropClick)="vizOpen.set(false)" (detach)="vizOpen.set(false)">
            <div class="pc-popup pop" [pcPopupFit]="viz">
              <pc-visualizer-card [config]="cfg.visualizer" [knobCount]="editor.knobCount()" [sliderCount]="editor.sliderCount()"
                                  [hasLabels]="editor.isPro()" [hasLogo]="editor.hasLogo()" [perControl]="editor.isCustom()"
                                  [template]="editor.visualizerOnly()" [serial]="editor.serial() ?? ''"
                                  (configChange)="editor.setVisualizer($event)"></pc-visualizer-card>
            </div>
          </ng-template>
        }
        <ng-content></ng-content>
        <span class="spacer"></span>
        @if (editor.hasGlobalLighting()) {
          <button type="button" class="trigger" role="combobox" [attr.aria-expanded]="modeOpen()" title="Lighting"
                  cdkOverlayOrigin #mode="cdkOverlayOrigin" (click)="modeOpen.set(!modeOpen())">
            <span class="micro-label">LIGHTING</span>
            <span class="val">
              <span class="swatch" [class]="'swatch ' + editor.modeChip().swatch">
                @if (editor.modeChip().swatch === 'custom') { <pc-icon name="grid" [size]="13"></pc-icon> }
              </span>
              {{ editor.modeChip().label }}
            </span>
            <pc-icon name="chevron-down" [size]="13" [strokeWidth]="2.5"></pc-icon>
          </button>
          <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="mode" [cdkConnectedOverlayOpen]="modeOpen()"
                       [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                       [cdkConnectedOverlayPositions]="rightPositions" [cdkConnectedOverlayWidth]="420"
                       (backdropClick)="modeOpen.set(false)" (detach)="modeOpen.set(false)">
            <div class="pc-popup pop" [pcPopupFit]="mode">
              <div class="block">
                <span class="micro-label">MODE</span>
                <div class="mode-grid">
                  @for (chip of chips; track chip.value) {
                    <button class="mode-chip" [class.span2]="chip.span2" [class.active]="cfg.lightingMode === chip.value"
                            (click)="editor.setMode(chip.value)">
                      <span [class]="'swatch ' + chip.swatch">
                        @if (chip.swatch === 'custom') { <pc-icon name="grid" [size]="13"></pc-icon> }
                      </span>
                      <span class="chip-lbl">{{ chip.label }}</span>
                    </button>
                  }
                </div>
              </div>
              @if (cfg.lightingMode === 'CUSTOM' && editor.usesAudioLevel()) {
                <div class="block">
                  <span class="micro-label">AUDIO LEVEL RESPONSE</span>
                  <pc-select [options]="editor.curveOptions()" [value]="cfg.audioLevelCurve || editor.linearId" [block]="true"
                             (valueChange)="editor.setAudioLevelCurve($any($event))"></pc-select>
                  <span class="hint">How the audio-level lights brighten with loudness, for this whole device. A curve that rises slowly at first shows more of the changes in loud music.</span>
                </div>
              }
            </div>
          </ng-template>
        }
      </div>
    }
  `,
  styles: [`
    :host { display: block; }
    .bar { display: flex; align-items: center; gap: 8px; min-height: 40px; }
    .spacer { flex: 1; }
    .trigger {
      display: inline-flex; align-items: center; gap: 9px; cursor: pointer;
      background: var(--panel); border: 1px solid var(--raised-line); border-radius: var(--r-md);
      padding: 9px 13px; color: var(--text-1); font-family: var(--font-ui); font-size: 13px;
    }
    .trigger:hover { border-color: var(--line-2); }
    .trigger:focus-visible { outline: 2px solid var(--accent-fg); outline-offset: 1px; }
    .trigger .micro-label { font-family: var(--font-mono); font-size: 10px; color: var(--text-3); letter-spacing: .04em; }
    .trigger .val { display: inline-flex; align-items: center; gap: 7px; white-space: nowrap; }
    .trigger > pc-icon { color: var(--text-2); }

    .pop { padding: 14px; gap: 14px; }
    .block { display: flex; flex-direction: column; gap: 12px; }
    .block .micro-label { color: var(--text-3); }
    .hint { font-size: 11.5px; color: var(--text-2); line-height: 1.45; }

    .mode-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
    .mode-chip {
      display: flex; align-items: center; gap: 9px; padding: 11px 12px; border-radius: 10px;
      background: var(--panel); border: 1px solid var(--line); color: var(--text-soft);
      cursor: pointer; text-align: left; font-size: 13px; transition: background .12s, border-color .12s;
    }
    .mode-chip:hover { border-color: var(--line-2); }
    .mode-chip.span2 { grid-column: span 2; }
    .mode-chip.active { background: var(--accent-tint); border-color: var(--accent-border-2); }
    .mode-chip.active .chip-lbl { color: var(--accent-text); }
    .chip-lbl { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }

    .swatch { width: 18px; height: 18px; border-radius: 5px; flex: none; display: inline-flex; align-items: center; justify-content: center; box-sizing: border-box; }
    .swatch.solid { background: var(--accent); }
    .swatch.rainbow { background: linear-gradient(90deg, #FF4D4D, #FFB020, #3BE06A, #3B6BFF); }
    .swatch.wave { background: linear-gradient(90deg, #3B6BFF, #A06BFF); }
    .swatch.breath { background: #FF36C8; }
    .swatch.custom { background: var(--input); border: 1px solid var(--line-2); color: var(--text-2); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LightingBarComponent {
  readonly editor = inject(LightingEditor);
  readonly chips = MODE_CHIPS;
  readonly vizOpen = signal(false);
  readonly modeOpen = signal(false);

  readonly leftPositions: ConnectedPosition[] = [
    { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 6 },
    { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom', offsetY: -6 },
  ];
  readonly rightPositions: ConnectedPosition[] = [
    { originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top', offsetY: 6 },
    { originX: 'end', originY: 'top', overlayX: 'end', overlayY: 'bottom', offsetY: -6 },
  ];
}
