import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { ColorPickerComponent, SegmentedComponent, SegmentOption, SliderComponent, ToggleComponent } from '../../ui';
import { LightingEditor } from './lighting-editor.service';

/** The parameters of a whole-device lighting mode (Solid, Rainbow, Wave, Breath), shown in the control page's Color view
 *  where per-control colors show in Per-control mode. */
@Component({
  selector: 'pc-lighting-params',
  standalone: true,
  imports: [ColorPickerComponent, SegmentedComponent, SliderComponent, ToggleComponent],
  template: `
    @if (editor.config(); as cfg) {
    @switch (cfg.lightingMode) {
      @case ('ALL_COLOR') {
        <div class="block">
          <span class="micro-label">SOLID PARAMETERS</span>
          <pc-color-picker label="Color" [value]="cfg.allColor" (valueChange)="editor.set('allColor', $event)"></pc-color-picker>
        </div>
      }
      @case ('ALL_RAINBOW') {
        <div class="block">
          <span class="micro-label">RAINBOW PARAMETERS</span>
          <div class="param-row">
            <span class="lbl">Phase shift</span><span class="raw mono">{{ editor.u8(cfg.rainbowPhaseShift) }}</span>
          </div>
          <pc-slider [value]="editor.u8(cfg.rainbowPhaseShift)" [min]="0" [max]="255"
                     (valueChange)="editor.setByte('rainbowPhaseShift', $event)" (changeEnd)="editor.setByte('rainbowPhaseShift', $event)"></pc-slider>
          <div class="param-row">
            <span class="lbl">Speed</span><span class="raw mono">{{ editor.u8(cfg.rainbowSpeed) }}</span>
          </div>
          <pc-slider [value]="editor.u8(cfg.rainbowSpeed)" [min]="0" [max]="255"
                     (valueChange)="editor.setByte('rainbowSpeed', $event)" (changeEnd)="editor.setByte('rainbowSpeed', $event)"></pc-slider>
          <div class="param-row">
            <span class="lbl">Brightness</span><span class="raw mono">{{ editor.u8(cfg.rainbowBrightness) }}</span>
          </div>
          <pc-slider [value]="editor.u8(cfg.rainbowBrightness)" [min]="0" [max]="255"
                     (valueChange)="editor.setByte('rainbowBrightness', $event)" (changeEnd)="editor.setByte('rainbowBrightness', $event)"></pc-slider>
          <div class="toggle-row">
            <span class="lbl">Reverse direction</span>
            <pc-toggle [value]="editor.flagOn(cfg.rainbowReverse)" (valueChange)="editor.setFlag('rainbowReverse', $event)"></pc-toggle>
          </div>
          <!-- Vertical rainbow is a PCPanel Mini-only hardware feature; on Pro/RGB it is unsupported. -->
          @if (editor.isMini()) {
            <div class="seg-row">
              <span class="lbl">Orientation</span>
              <pc-segmented [options]="orientationOptions" [value]="editor.orientation()" (valueChange)="editor.setOrientation($event)"></pc-segmented>
            </div>
          }
        </div>
      }
      @case ('ALL_WAVE') {
        <div class="block">
          <span class="micro-label">WAVE PARAMETERS</span>
          <div class="param-row">
            <span class="lbl">Hue</span><span class="raw mono">{{ editor.u8(cfg.waveHue) }}</span>
          </div>
          <pc-slider [value]="editor.u8(cfg.waveHue)" [min]="0" [max]="255"
                     (valueChange)="editor.setByte('waveHue', $event)" (changeEnd)="editor.setByte('waveHue', $event)"></pc-slider>
          <div class="param-row">
            <span class="lbl">Speed</span><span class="raw mono">{{ editor.u8(cfg.waveSpeed) }}</span>
          </div>
          <pc-slider [value]="editor.u8(cfg.waveSpeed)" [min]="0" [max]="255"
                     (valueChange)="editor.setByte('waveSpeed', $event)" (changeEnd)="editor.setByte('waveSpeed', $event)"></pc-slider>
          <div class="param-row">
            <span class="lbl">Brightness</span><span class="raw mono">{{ editor.u8(cfg.waveBrightness) }}</span>
          </div>
          <pc-slider [value]="editor.u8(cfg.waveBrightness)" [min]="0" [max]="255"
                     (valueChange)="editor.setByte('waveBrightness', $event)" (changeEnd)="editor.setByte('waveBrightness', $event)"></pc-slider>
          <div class="toggle-row">
            <span class="lbl">Reverse</span>
            <pc-toggle [value]="editor.flagOn(cfg.waveReverse)" (valueChange)="editor.setFlag('waveReverse', $event)"></pc-toggle>
          </div>
          <div class="toggle-row">
            <span class="lbl">Bounce</span>
            <pc-toggle [value]="editor.flagOn(cfg.waveBounce)" (valueChange)="editor.setFlag('waveBounce', $event)"></pc-toggle>
          </div>
        </div>
      }
      @case ('ALL_BREATH') {
        <div class="block">
          <span class="micro-label">BREATH PARAMETERS</span>
          <div class="param-row">
            <span class="lbl">Hue</span><span class="raw mono">{{ editor.u8(cfg.breathHue) }}</span>
          </div>
          <pc-slider [value]="editor.u8(cfg.breathHue)" [min]="0" [max]="255"
                     (valueChange)="editor.setByte('breathHue', $event)" (changeEnd)="editor.setByte('breathHue', $event)"></pc-slider>
          <div class="param-row">
            <span class="lbl">Speed</span><span class="raw mono">{{ editor.u8(cfg.breathSpeed) }}</span>
          </div>
          <pc-slider [value]="editor.u8(cfg.breathSpeed)" [min]="0" [max]="255"
                     (valueChange)="editor.setByte('breathSpeed', $event)" (changeEnd)="editor.setByte('breathSpeed', $event)"></pc-slider>
          <div class="param-row">
            <span class="lbl">Brightness</span><span class="raw mono">{{ editor.u8(cfg.breathBrightness) }}</span>
          </div>
          <pc-slider [value]="editor.u8(cfg.breathBrightness)" [min]="0" [max]="255"
                     (valueChange)="editor.setByte('breathBrightness', $event)" (changeEnd)="editor.setByte('breathBrightness', $event)"></pc-slider>
        </div>
      }
    }

    }
  `,
  styles: [`
    :host { display: block; }
    .block { display: flex; flex-direction: column; gap: 12px; }
    .block .micro-label { color: var(--text-3); }
    .lbl { font-size: 13px; color: var(--text-2); }
    .raw { font-size: 12px; color: var(--text-soft); }
    .param-row { display: flex; align-items: center; justify-content: space-between; }
    .toggle-row, .seg-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LightingParamsComponent {
  readonly editor = inject(LightingEditor);
  readonly orientationOptions: SegmentOption[] = [
    { value: 'h', label: 'Horizontal' },
    { value: 'v', label: 'Vertical' },
  ];
}
