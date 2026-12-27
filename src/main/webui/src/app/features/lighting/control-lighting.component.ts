import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { ColorPickerComponent, SelectComponent } from '../../ui';
import { LightTargetComponent } from './light-target.component';
import { SensorLightFieldComponent } from './sensor-light-field.component';
import { KNOB_MODES, LABEL_MODES, LightingEditor, LOGO_MODES, SLIDER_MODES } from './lighting-editor.service';

/**
 * The lighting of one control in Per-control mode: a knob, a slider with its label side by side, or the logo. Shown
 * in the control page's Color view; edits the page's {@link LightingEditor}. "Off" writes STATIC black so the light really goes
 * off on the device.
 */
@Component({
  selector: 'pc-control-lighting',
  standalone: true,
  imports: [SelectComponent, ColorPickerComponent, LightTargetComponent, SensorLightFieldComponent],
  template: `
    @if (editor.config()) {
      <div class="cl" [class.cols]="kind() === 'slider' && editor.isPro()">
        @switch (kind()) {
          @case ('dial') {
            @let i = index();
            @let ui = editor.knobUiMode(i);
            <pc-select class="mode" [options]="editor.modes(knobModes)" [value]="ui" (valueChange)="editor.setKnobUiMode(i, $any($event))"></pc-select>
            @if (ui === 'sensor') {
              <pc-sensor-light-field [value]="editor.knobAt(i).sensor" (valueChange)="editor.setKnob(i, 'sensor', $event)"></pc-sensor-light-field>
            } @else if (ui !== 'off' && ui !== 'base') {
              <pc-color-picker label="Color" [value]="editor.knobAt(i).color1" (valueChange)="editor.setKnob(i, 'color1', $event)"></pc-color-picker>
            }
            @if (ui !== 'off' && ui !== 'base') {
              @if (ui === 'gradient' || ui === 'level') {
                <pc-color-picker [label]="ui === 'level' ? 'Quiet color' : 'Color 2'" [value]="editor.knobAt(i).color2" (valueChange)="editor.setKnob(i, 'color2', $event)"></pc-color-picker>
              }
              @if (ui === 'level') {
                <pc-light-target label="Level of" followLabel="What this control controls (else default speakers)"
                                 [value]="editor.knobAt(i).audioLevelSource" (valueChange)="editor.setKnob(i, 'audioLevelSource', $event)"></pc-light-target>
              }
            }
          }
          @case ('slider') {
            @let j = sliderPos();
            @let ui = editor.sliderUiMode(j);
            @let lui = editor.sliderLabelUiMode(j);
            <div class="grp">
            <div class="grp-label">SLIDER</div>
            <pc-select class="mode" [options]="editor.modes(sliderModes)" [value]="ui" (valueChange)="editor.setSliderUiMode(j, $any($event))"></pc-select>
            @if (ui === 'sensor') {
              <pc-sensor-light-field [value]="editor.sliderAt(j).sensor" (valueChange)="editor.setSlider(j, 'sensor', $event)"></pc-sensor-light-field>
            } @else if (ui !== 'off' && ui !== 'base') {
              <pc-color-picker label="Color" [value]="editor.sliderAt(j).color1" (valueChange)="editor.setSlider(j, 'color1', $event)"></pc-color-picker>
            }
            @if (ui !== 'off' && ui !== 'base') {
              @if (ui === 'static-gradient' || ui === 'gradient' || ui === 'level') {
                <pc-color-picker [label]="ui === 'level' ? 'Quiet color' : 'Color 2'" [value]="editor.sliderAt(j).color2" (valueChange)="editor.setSlider(j, 'color2', $event)"></pc-color-picker>
              }
              @if (ui === 'level') {
                <pc-light-target label="Level of" followLabel="What this control controls (else default speakers)"
                                 [value]="editor.sliderAt(j).audioLevelSource" (valueChange)="editor.setSlider(j, 'audioLevelSource', $event)"></pc-light-target>
              }
            }
            </div>
            @if (editor.isPro()) {
              <div class="grp label-grp">
              <div class="grp-label">LABEL</div>
              <pc-select class="mode" [options]="labelModes" [value]="lui" (valueChange)="editor.setSliderLabelUiMode(j, $any($event))"></pc-select>
              @if (lui === 'static') {
                <pc-color-picker label="Color" [value]="editor.sliderLabelAt(j).color" (valueChange)="editor.setSliderLabel(j, 'color', $event)"></pc-color-picker>
              }
              @if (lui === 'sensor') {
                <pc-sensor-light-field [value]="editor.sliderLabelAt(j).sensor" (valueChange)="editor.setSliderLabel(j, 'sensor', $event)"></pc-sensor-light-field>
              }
                @if (lui === 'static' || lui === 'sensor') { <div class="pc-hint">A label with a color of its own does not change with a condition.</div> }
              </div>
            }
          }
          @case ('logo') {
            @let logo = editor.logo();
            @let lm = editor.logoUiMode();
            <pc-select class="mode" [options]="editor.modes(logoModes)" [value]="lm" (valueChange)="editor.setLogoUiMode($any($event))"></pc-select>
            @if (lm === 'static' || lm === 'level') {
              <pc-color-picker label="Color" [value]="logo.color" (valueChange)="editor.setLogo('color', $event)"></pc-color-picker>
            }
            @if (lm === 'sensor') {
              <pc-sensor-light-field [value]="logo.sensor" (valueChange)="editor.setLogo('sensor', $event)"></pc-sensor-light-field>
            }
            @if (lm === 'level') {
              <pc-light-target label="Level of" followLabel="Default speakers"
                               [value]="logo.audioLevelSource" (valueChange)="editor.setLogo('audioLevelSource', $event)"></pc-light-target>
            }
          }
        }
      </div>
    }
  `,
  styles: [`
    .cl { display: flex; flex-direction: column; gap: 8px; }
    .grp-label { font-family: var(--font-mono); font-size: 9px; letter-spacing: .12em; color: var(--text-3); margin-top: 4px; }
    .mode { align-self: flex-start; }
    .grp { display: flex; flex-direction: column; gap: 8px; min-width: 0; }
    .cl.cols { display: grid; grid-template-columns: 1fr 1fr; align-items: stretch; gap: 0; }
    .cl.cols .grp:first-child { padding-right: 24px; }
    .cl.cols .label-grp { border-left: 1px solid var(--line); padding-left: 24px; }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ControlLightingComponent {
  readonly editor = inject(LightingEditor);

  readonly kind = input.required<'dial' | 'slider' | 'logo'>();
  /** The analog index of a knob or slider. */
  readonly index = input<number>(0);
  /** Position of this slider among the device's sliders (Pro index 5 → 0). */
  readonly sliderPos = computed(() => this.editor.caps.sliderNumber(this.index()));

  readonly knobModes = KNOB_MODES;
  readonly sliderModes = SLIDER_MODES;
  readonly labelModes = LABEL_MODES;
  readonly logoModes = LOGO_MODES;
}
