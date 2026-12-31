import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, model, signal, untracked } from '@angular/core';
import { OverlayModule } from '@angular/cdk/overlay';
import { CdkDragDrop, DragDropModule, moveItemInArray } from '@angular/cdk/drag-drop';
import { RouterLink } from '@angular/router';
import { HttpClient, httpResource } from '@angular/common/http';
import { CommandDef, CommandKind, COMMAND_BY_TYPE, defaultFocusApp, FieldDef, isLevelReadable, LiveSource, StepReading } from './command-catalog';
import { AppChipsComponent } from './app-chips.component';
import { CommandPickerComponent } from './command-picker.component';
import { commandIcon } from './command-rows';
import { commandTitle } from './describe-command';
import { actionCurve, mappingCurve, TrimRange } from './mapping-curve.util';
import { DEFAULT_INPUT, DEFAULT_INPUT_LABEL, DEFAULT_OUTPUT, DEFAULT_OUTPUT_LABEL, deviceSelectOptions, NamedDevice } from './device-options.util';
import { GnomeFocusService } from '../../services/gnome-focus.service';
import { IntegrationDataService, VoiceMeeterParams } from './integration-data.service';
import { appRefLabel } from './app-ref';
import { CurveDefinition, HomeAssistantEntityDto } from '../../models/generated/backend.types';
import {
  AppFieldComponent, AppPickerComponent, ColorPickerComponent, IconComponent, IconName, KeyRecorderComponent, NumberFieldDirective, PickerItem, SegmentedComponent, SegmentOption,
  SelectComponent, SelectOption, SliderComponent, ToggleComponent,
} from '../../ui';
import { TemplateContext } from '../../services/template.service';
import { DeviceStateService } from '../../services/device-state.service';
import { safeResource } from '../../services/safe-resource';
import { TemplateInputComponent } from '../conditions/template-editor.component';

type DeviceField = Extract<FieldDef, { kind: 'device' }>;

type Cmd = Record<string, any>;

/**
 * Generic editor for one command. Renders the command's `fields` from the
 * catalog and two-way binds [(command)]. Dial commands also get the input-mapping
 * editor (invert + start/end with a curve preview), bound to `command.dialParams`.
 */
@Component({
  selector: 'pc-command-fields',
  standalone: true,
  // Self-referenced (CommandFieldsComponent) so each stepped-switch band can host a nested action editor.
  imports: [NumberFieldDirective, NgTemplateOutlet, OverlayModule, DragDropModule, RouterLink, IconComponent, ToggleComponent, SelectComponent, AppFieldComponent, AppPickerComponent, KeyRecorderComponent, SegmentedComponent, ColorPickerComponent, SliderComponent, TemplateInputComponent, CommandFieldsComponent, CommandPickerComponent, AppChipsComponent],
  template: `
    @if (mappingOnly()) {
      @if (command()['dialParams']) {
        <div class="fields"><ng-container [ngTemplateOutlet]="mappingTpl" [ngTemplateOutletContext]="{ only: true }"></ng-container></div>
      }
    } @else {
      @if (gnomeFocus.problemFor(command()._type); as problem) {
        <div class="bands-hint warn gnome-hint">{{ problem }} <a class="ha-link" routerLink="/settings/general">Open settings</a></div>
      }
    <div class="fields">
      @for (g of fieldGroups(); track $index) {
        @if (g.head; as h) {
          <div class="step-group" [class.divided]="!$first">
            <div class="group-head">
              <span class="micro-label">{{ h.label }}</span>
              @if (h.help) {
                <span class="help" tabindex="0" (mouseenter)="helpOpen.set(h.label)" (mouseleave)="helpOpen.set(null)"
                      (focus)="helpOpen.set(h.label)" (blur)="helpOpen.set(null)"><pc-icon name="help-circle" [size]="13"></pc-icon></span>
                @if (helpOpen() === h.label) { <div class="tip" role="tooltip">{{ h.help }}</div> }
              }
            </div>
            <div class="group-grid" [style.grid-template-columns]="'repeat(' + g.cols + ', minmax(0, 1fr))'">
              @for (f of g.fields; track f.kind + ($any(f).key || '')) {
                <ng-container [ngTemplateOutlet]="fieldTpl" [ngTemplateOutletContext]="{ $implicit: f }"></ng-container>
              }
            </div>
          </div>
        } @else {
          @for (f of g.fields; track f.kind + ($any(f).key || '')) {
            <ng-container [ngTemplateOutlet]="fieldTpl" [ngTemplateOutletContext]="{ $implicit: f }"></ng-container>
          }
        }
      }

      @if (steps() && takesLevel() && !hasOwnStep()) {
        <div class="field-block">
          <div class="flabel">Change per step (%)</div>
          <div class="percent-row">
            <pc-slider [value]="stepPercent()" [min]="1" [max]="10" (valueChange)="setDial('step', $event)"></pc-slider>
            <input class="pc-input mono percent-input" type="number" min="1" max="10"
                   [pcNumber]="stepPercent()" (pcNumberChange)="setDial('step', round($event))">
          </div>
        </div>
      }

      @if (showMapping() && command()['dialParams'] && !steps()) {
        <ng-container [ngTemplateOutlet]="mappingTpl"></ng-container>
      }

      @if (!visibleFields().length && !(showMapping() && command()['dialParams']) && !(steps() && takesLevel())) {
        <div class="no-fields">No options for this action.</div>
      }
    </div>
    }
    <ng-template #fieldTpl let-f>
        @switch (f.kind) {
          @case ('text') {
            <div class="field-block">
              <div class="flabel">{{ $any(f).label }}</div>
              @if ($any(f).template) {
                <pc-template-input [placeholder]="$any(f).placeholder || ''" [context]="fieldTemplateContext()"
                                   [value]="val($any(f).key) || ''" (valueChange)="set($any(f).key, $event)"></pc-template-input>
              } @else {
                <input class="pc-input" [class.mono]="$any(f).mono" [placeholder]="$any(f).placeholder || ''"
                       [value]="val($any(f).key) ?? ''" (input)="set($any(f).key, $any($event.target).value)">
              }
              @if ($any(f).now && nowField()) {
                <div class="preview"><span class="plabel">Now</span><span class="pval">{{ nowText() }}</span></div>
              }
            </div>
          }
          @case ('textarea') {
            <div class="field-block">
              <div class="flabel">{{ $any(f).label }}</div>
              @if ($any(f).template) {
                <pc-template-input [placeholder]="$any(f).placeholder || ''" [context]="fieldTemplateContext()"
                                   [value]="val($any(f).key) || ''" (valueChange)="set($any(f).key, $event)"></pc-template-input>
              } @else {
                <textarea class="pc-input mono ta" [attr.rows]="$any(f).rows || 3" [placeholder]="$any(f).placeholder || ''"
                          [value]="val($any(f).key)" (input)="set($any(f).key, $any($event.target).value)"></textarea>
              }
            </div>
          }
          @case ('ha-help') {
            <div class="ha-help">
              @if (haBuildUrl(); as url) {
                <a class="ha-link" [href]="url" target="_blank" rel="noopener">
                  <pc-icon name="external-link" [size]="13"></pc-icon> Build this action in Home Assistant
                </a>
              }
              <a class="ha-link" routerLink="/settings/homeassistant">
                <pc-icon name="settings" [size]="13"></pc-icon> Manage servers
              </a>
              @if ($any(f).withValue) {
                <div class="ha-hint">Use <code>{{ valueToken }}</code> where the {{ steps() ? 'value' : 'mapped dial value' }} should go.</div>
              }
            </div>
          }
          @case ('number') {
            <div class="field-block">
              <div class="flabel">{{ $any(f).label }}</div>
              <input class="pc-input mono" type="number" [min]="$any(f).min" [max]="$any(f).max" [placeholder]="numberPlaceholder($any(f).key)"
                     [pcNumber]="val($any(f).key)" (pcNumberChange)="set($any(f).key, $event)"
                     [pcNumberOptional]="$any(f).key === 'stepValue'" (pcNumberCleared)="set($any(f).key, null)">
            </div>
          }
          @case ('percent') {
            <div class="field-block">
              <div class="flabel">{{ $any(f).label }}</div>
              <div class="percent-row">
                <pc-slider [value]="val($any(f).key) ?? 0" [min]="0" [max]="100" (valueChange)="set($any(f).key, $event)"></pc-slider>
                <input class="pc-input mono percent-input" type="number" min="0" max="100"
                       [pcNumber]="val($any(f).key) ?? 0" (pcNumberChange)="set($any(f).key, $event)">
              </div>
            </div>
          }
          @case ('toggle') {
            <div class="row-between toggle-row">
              <span class="rlabel" [class.help-label]="$any(f).help">{{ $any(f).label }}
                @if ($any(f).help) {
                  <span class="help" tabindex="0" (mouseenter)="helpOpen.set($any(f).key)" (mouseleave)="helpOpen.set(null)"
                        (focus)="helpOpen.set($any(f).key)" (blur)="helpOpen.set(null)"><pc-icon name="help-circle" [size]="13"></pc-icon></span>
                  @if (helpOpen() === $any(f).key) { <div class="tip" role="tooltip">{{ $any(f).help }}</div> }
                }
              </span>
              <pc-toggle [value]="!!val($any(f).key)" [disabled]="toggleDisabled($any(f))" (valueChange)="set($any(f).key, $event)"></pc-toggle>
            </div>
          }
          @case ('select') {
            <div class="field-block">
              <div class="flabel">{{ $any(f).label }}</div>
              <pc-select [block]="true" [options]="$any(f).options" [value]="val($any(f).key)"
                         (valueChange)="set($any(f).key, $event)"></pc-select>
            </div>
          }
          @case ('control') {
            <div class="field-block">
              <div class="flabel">{{ $any(f).label }}</div>
              <pc-select [block]="true" [options]="controlOpts($any(f))" [value]="controlValue($any(f))" placeholder="Choose a dial"
                         (valueChange)="set($any(f).key, $event)"></pc-select>
            </div>
          }
          @case ('mute') {
            <div class="field-block">
              <div class="flabel">{{ $any(f).label }}</div>
              <pc-select [block]="true" [options]="muteOpts" [value]="val($any(f).key)"
                         (valueChange)="set($any(f).key, $event)"></pc-select>
            </div>
          }
          @case ('volume-mute') {
            <div class="field-block">
              <div class="flabel">Mute</div>
              <pc-segmented [options]="volumeMuteModes" [value]="volumeMute($any(f).unmuteKey)"
                            (valueChange)="setVolumeMute($any(f).unmuteKey, $event)"></pc-segmented>
            </div>
          }
          @case ('select-live') {
            <div class="field-block">
              <div class="flabel">{{ $any(f).label }}</div>
              <pc-select [block]="true" [options]="liveOptions($any(f).source)" [value]="val($any(f).key)"
                         [searchable]="!!$any(f).searchable" [allowCustom]="!!$any(f).allowCustom"
                         placeholder="—" (valueChange)="set($any(f).key, $event)"></pc-select>
            </div>
          }
          @case ('ha-light') {
            <div class="field-block">
              <div class="flabel">Light follows</div>
              <pc-select [block]="true" [options]="haLightOptions()" [value]="val($any(f).key) || ''"
                         [searchable]="true" [allowCustom]="true" (valueChange)="set($any(f).key, $event)"></pc-select>
            </div>
          }
          @case ('device') {
            <div class="field-block">
              <div class="flabel">{{ $any(f).label }}</div>
              <pc-select [block]="true" [options]="deviceOptions($any(f), val($any(f).key))"
                         [value]="val($any(f).key)" [searchable]="true" [allowCustom]="!!$any(f).nameKey"
                         placeholder="—" (valueChange)="setDevice($any(f), $event)"></pc-select>
            </div>
          }
          @case ('apps') {
            <div class="field-block">
              <div class="flabel">{{ $any(f).label }}</div>
              <div class="chips" cdkDropList cdkDropListOrientation="mixed" (cdkDropListDropped)="reorder($any(f).key, $event)">
                @for (p of asArray($any(f).key); track p) {
                  <span class="pc-chip drag" cdkDrag title="Drag to reorder">
                    <pc-icon class="grip" name="grip" [size]="12"></pc-icon>{{ appLabel(p) }}<span class="x" (click)="removeFromArray($any(f).key, p)"><pc-icon name="x" [size]="11" [strokeWidth]="2.5"></pc-icon></span>
                  </span>
                }
                <button class="pc-chip dashed" cdkOverlayOrigin #ao="cdkOverlayOrigin" (click)="appsOpen.set($any(f).key); data.refreshProcesses()">
                  <pc-icon name="plus" [size]="12"></pc-icon> {{ $any(f).single ? 'choose app' : 'add app' }}
                </button>
                <ng-template cdkConnectedOverlay [cdkConnectedOverlayOrigin]="ao" [cdkConnectedOverlayOpen]="appsOpen() === $any(f).key"
                             [cdkConnectedOverlayHasBackdrop]="true" cdkConnectedOverlayBackdropClass="cdk-overlay-transparent-backdrop"
                             [cdkConnectedOverlayWidth]="300" [cdkConnectedOverlayOffsetY]="6"
                             (backdropClick)="appsOpen.set(null)" (detach)="appsOpen.set(null)">
                  <pc-app-picker [items]="$any(f).everythingElse ? data.volumeTargetItems() : data.processItems()" [multi]="!$any(f).single"
                                 [value]="asArray($any(f).key)" (valueChange)="set($any(f).key, $event)"
                                 (picked)="appsOpen.set(null)"></pc-app-picker>
                </ng-template>
              </div>
            </div>
          }
          @case ('devices-list') {
            <div class="field-block">
              <div class="flabel">{{ $any(f).label }}</div>
              <pc-app-picker [items]="data.deviceItems()" [multi]="true"
                             [value]="asArray($any(f).key)" (valueChange)="set($any(f).key, $event)"
                             placeholder="Search devices…"></pc-app-picker>
            </div>
          }
          @case ('displays') {
            <div class="field-block displays">
              <div class="row-between">
                <span class="rlabel">All displays</span>
                <pc-toggle [value]="asArray($any(f).key).length === 0" [disabled]="asArray($any(f).key).length === 0"
                           (valueChange)="$event && set($any(f).key, [])"></pc-toggle>
              </div>
              @for (d of displayOptions(asArray($any(f).key), $any(f).use); track d.id) {
                <div class="row-between">
                  <span class="rlabel">{{ d.name }}</span>
                  <pc-toggle [value]="asArray($any(f).key).includes(d.id)" (valueChange)="toggleInArray($any(f).key, d.id, $event)"></pc-toggle>
                </div>
              }
              @if ($any(f).use === 'power') {
              <div class="bands-hint">All displays: the PC puts every screen to sleep, as after a while unused; moving the mouse or a key wakes them.</div>
              <div class="bands-hint">Chosen displays: a press turns them off, the next one back on, through the monitor cable (DDC/CI, on in the monitor's menu). It depends on the monitor: some switch fully off and only come back with their power button, some ignore it. Laptop screens only turn off with All displays.</div>
              }
            </div>
          }
          @case ('streamdeck-action') {
            <div class="field-block">
              <div class="flabel">Action on the MCP Deck</div>
              <pc-select [block]="true" [options]="streamDeckOptions()" [value]="val('actionId')" [searchable]="true"
                         placeholder="—" (valueChange)="setStreamDeckAction($event)"></pc-select>
              @if (streamDeckHint(); as hint) { <div class="bands-hint focus-hint">{{ hint }}</div> }
            </div>
          }
          @case ('wavelink-target') {
            <div class="field-block">
              <div class="flabel">{{ wlPrimaryLabel() }}</div>
              <pc-select [block]="true" [options]="liveOptions(wlPrimarySource())" [value]="val('id1')"
                         placeholder="—" (valueChange)="set('id1', $event)"></pc-select>
            </div>
            @if (val('commandType') === 'Mix') {
              <div class="field-block">
                <div class="flabel">Mix</div>
                <pc-select [block]="true" [options]="liveOptions('wl-mixes')" [value]="val('id2')"
                           placeholder="—" (valueChange)="set('id2', $event)"></pc-select>
              </div>
            }
          }
          @case ('keystroke') {
            <div class="field-block">
              <div class="flabel">Mode</div>
              <pc-segmented [options]="keyModes" [value]="val('type')" (valueChange)="set('type', $event)"></pc-segmented>
              <div style="height:10px"></div>
              @if (val('type') === 'TEXT') {
                <textarea class="pc-input mono ta" rows="4" placeholder="Text to type…"
                          [value]="val('text')" (keydown)="onTypeTextKey($event)"
                          (input)="set('text', $any($event.target).value)"></textarea>
              } @else {
                <pc-key-recorder [value]="val('keystroke')" (valueChange)="set('keystroke', $event)"></pc-key-recorder>
              }
            </div>
          }
          @case ('open-or-focus') {
            <div class="field-block">
              <pc-segmented [options]="openModes" [value]="openMode()" (valueChange)="setOpenMode($event)"></pc-segmented>
            </div>
            @switch (openMode()) {
              @case ('app') {
                <div class="field-block">
                  <div class="flabel">App</div>
                  <pc-app-field [items]="openTargets()" [value]="val('shortcut') || ''" placeholder="Pick an app"
                                (opened)="loadOpenTargets()" (valueChange)="pickApp($event)"></pc-app-field>
                </div>
                <div class="field-block">
                  <div class="flabel">When it already runs</div>
                  <pc-segmented [options]="runningModes" [value]="runningMode()" (valueChange)="setRunningMode($event!)"></pc-segmented>
                  <div class="bands-hint focus-hint">{{ runningHint() }}</div>
                </div>
                <div class="row-between">
                  <span class="rlabel">Minimize when in front</span>
                  <pc-toggle [value]="!!val('minimizeIfFocused')" [disabled]="!val('focusIfRunning')"
                             (valueChange)="set('minimizeIfFocused', $event)"></pc-toggle>
                </div>
                <div class="bands-hint focus-hint">When its window is already in front, a press minimizes it, so the button toggles {{ appName() }}.</div>
              }
              @case ('website') {
                <div class="field-block">
                  <div class="flabel">Web address</div>
                  <input class="pc-input mono" placeholder="https://example.com" [value]="val('shortcut') || ''"
                         (input)="setTarget($any($event.target).value)" (blur)="normaliseWebsite()">
                  <div class="bands-hint focus-hint">Opens in your default browser.</div>
                </div>
              }
              @case ('file') {
                <div class="field-block">
                  <div class="flabel">Path</div>
                  <input class="pc-input mono" placeholder="A folder or file" [value]="val('shortcut') || ''"
                         (input)="setTarget($any($event.target).value)">
                  <div class="bands-hint focus-hint">A folder opens in your file manager, a file in the app that opens that kind of file.</div>
                </div>
              }
            }
          }
          @case ('end-program') {
            <div class="field-block">
              <pc-segmented [options]="endModes" [value]="!!val('specific')" (valueChange)="set('specific', !!$event)"></pc-segmented>
            </div>
            @if (val('specific')) {
              <div class="field-block">
                <div class="flabel">Apps</div>
                <pc-app-chips [value]="asArray('apps')" (valueChange)="set('apps', $event)"></pc-app-chips>
              </div>
            }
          }
          @case ('analog-bands') {
            <div class="bands">
              @if (steps()) {
                <div class="bands-hint">A step goes to the next or the previous position and runs its actions once. It starts at position 1.</div>
                <div class="row-between">
                  <span class="rlabel help-label">Wrap around
                    <span class="help" tabindex="0" (mouseenter)="helpOpen.set('wrap')" (mouseleave)="helpOpen.set(null)"
                          (focus)="helpOpen.set('wrap')" (blur)="helpOpen.set(null)"><pc-icon name="help-circle" [size]="13"></pc-icon></span>
                    @if (helpOpen() === 'wrap') { <div class="tip" role="tooltip">After the last position comes the first, and before the first comes the last.</div> }
                  </span>
                  <pc-toggle [value]="!!val('wrap')" (valueChange)="set('wrap', $event)"></pc-toggle>
                </div>
              } @else {
                <div class="bands-hint">Split the travel into positions. Entering a position runs its actions once; moving within it does nothing. Leave gaps between positions for a dead zone.</div>
              }
              @for (b of bands(); track $index; let bi = $index) {
                <div class="band">
                  <div class="band-head">
                    <span class="band-no" [style.background]="b.color || '#3A3F4A'">{{ bi + 1 }}</span>
                    @if (!steps()) { <span class="band-range">{{ b.start }}–{{ b.end }}%</span> }
                    <span class="band-action-label">{{ bandSummary(b) }}</span>
                    <button class="band-del" (click)="removeBand(bi)"><pc-icon name="trash" [size]="13"></pc-icon></button>
                  </div>
                  @if (!steps()) {
                  <div class="band-grid">
                    <div class="pc-field">
                      <div class="pc-field-label">From %</div>
                      <input class="pc-field-input" type="number" min="0" max="100" [pcNumber]="b.start" (pcNumberChange)="setBand(bi, 'start', $event)">
                    </div>
                    <div class="pc-field">
                      <div class="pc-field-label">To %</div>
                      <input class="pc-field-input" type="number" min="0" max="100" [pcNumber]="b.end" (pcNumberChange)="setBand(bi, 'end', $event)">
                    </div>
                  </div>
                  }
                  @if (colorLights()) {
                  <div class="row-between">
                    <span class="rlabel">Feedback color</span>
                    <pc-toggle [value]="!!b.color?.trim()" (valueChange)="setBandColorOn(bi, $event)"></pc-toggle>
                  </div>
                  }
                  @if (colorLights() && b.color?.trim()) {
                    <pc-color-picker label="Color" [value]="b.color!" (valueChange)="setBand(bi, 'color', $event)"></pc-color-picker>
                  }
                  <div class="field-block">
                    <div class="flabel">Actions when entering this position</div>
                    @if (bandCmds(b).length) {
                      <div class="band-actions">
                        @for (cmd of bandCmds(b); track $index; let ci = $index) {
                          <div class="band-action-item" [class.expanded]="bandExpanded() === bandKey(bi, ci)">
                            <div class="bai-head" (click)="toggleBandAction(bi, ci)">
                              <pc-icon class="bai-icon" [name]="bandCmdIcon(cmd)" [size]="13"></pc-icon>
                              <span class="bai-name">{{ bandCmdLabel(cmd) }}</span>
                              <pc-icon class="bai-chev" [name]="bandExpanded() === bandKey(bi, ci) ? 'chevron-up' : 'chevron-down'" [size]="13"></pc-icon>
                              <button class="bai-del" (click)="$event.stopPropagation(); removeBandCmd(bi, ci)"><pc-icon name="trash" [size]="12"></pc-icon></button>
                            </div>
                            @if (bandExpanded() === bandKey(bi, ci) && bandCmdDef(cmd); as cdef) {
                              <div class="bai-body">
                                <pc-command-fields [def]="cdef" [command]="cmd" (commandChange)="setBandCmd(bi, ci, $event)" slotKind="button" [profiles]="profiles()" [colorLights]="colorLights()" [templateContext]="templateContext()"></pc-command-fields>
                              </div>
                            }
                          </div>
                        }
                      </div>
                    }
                    <pc-command-picker kind="button" triggerLabel="Add action" variant="subtle" (pick)="addBandCmd(bi, $event)"></pc-command-picker>
                  </div>
                </div>
              }
              <button class="pc-btn add-band" (click)="addBand()"><pc-icon name="plus" [size]="14"></pc-icon> Add position</button>
            </div>
          }
          @case ('step-actions') {
            <div class="bands">
              <div class="bands-hint">Runs the actions once for every step the control moves: for example the Up arrow per step up and the Down arrow per step down, or Ctrl + scroll to zoom.</div>
              @if (!steps()) {
              <div class="pc-field">
                <div class="pc-field-label">Steps per full turn (up to 255, every position)</div>
                <input class="pc-field-input" type="number" min="1" max="255" [pcNumber]="val('stepsPerTurn') ?? 20" (pcNumberChange)="set('stepsPerTurn', $event)">
              </div>
              }
              @if (!steps() && (val('stepsPerTurn') ?? 20) > 100) {
                <div class="bands-hint warn">Above about 100 steps, turn slowly: a quick turn sends several keystrokes at once and apps can miss some of them.</div>
              }
              @for (side of stepSides; track side.key) {
                <div class="field-block">
                  <div class="flabel">{{ side.label }}</div>
                  @if (nestedCmds(side.key).length) {
                    <div class="band-actions">
                      @for (cmd of nestedCmds(side.key); track $index; let ci = $index) {
                        <div class="band-action-item" [class.expanded]="bandExpanded() === side.key + ':' + ci">
                          <div class="bai-head" (click)="toggleNestedCmd(side.key, ci)">
                            <pc-icon class="bai-icon" [name]="bandCmdIcon(cmd)" [size]="13"></pc-icon>
                            <span class="bai-name">{{ bandCmdLabel(cmd) }}</span>
                            <pc-icon class="bai-chev" [name]="bandExpanded() === side.key + ':' + ci ? 'chevron-up' : 'chevron-down'" [size]="13"></pc-icon>
                            <button class="bai-del" (click)="$event.stopPropagation(); removeNestedCmd(side.key, ci)"><pc-icon name="trash" [size]="12"></pc-icon></button>
                          </div>
                          @if (bandExpanded() === side.key + ':' + ci && bandCmdDef(cmd); as cdef) {
                            <div class="bai-body">
                              <pc-command-fields [def]="cdef" [command]="cmd" (commandChange)="setNestedCmd(side.key, ci, $event)" slotKind="button" [profiles]="profiles()" [colorLights]="colorLights()" [templateContext]="templateContext()"></pc-command-fields>
                            </div>
                          }
                        </div>
                      }
                    </div>
                  }
                  <pc-command-picker kind="button" triggerLabel="Add action" variant="subtle" (pick)="addNestedCmd(side.key, $event)"></pc-command-picker>
                </div>
              }
            </div>
          }
          @case ('nested-commands') {
            <div class="field-block">
              <div class="flabel">{{ $any(f).label }}</div>
              @if (nestedCmds($any(f).key).length) {
                <div class="band-actions">
                  @for (cmd of nestedCmds($any(f).key); track $index; let ci = $index) {
                    <div class="band-action-item" [class.expanded]="bandExpanded() === $any(f).key + ':' + ci">
                      <div class="bai-head" (click)="toggleNestedCmd($any(f).key, ci)">
                        <pc-icon class="bai-icon" [name]="bandCmdIcon(cmd)" [size]="13"></pc-icon>
                        <span class="bai-name">{{ bandCmdLabel(cmd) }}</span>
                        <pc-icon class="bai-chev" [name]="bandExpanded() === $any(f).key + ':' + ci ? 'chevron-up' : 'chevron-down'" [size]="13"></pc-icon>
                        <button class="bai-del" (click)="$event.stopPropagation(); removeNestedCmd($any(f).key, ci)"><pc-icon name="trash" [size]="12"></pc-icon></button>
                      </div>
                      @if (bandExpanded() === $any(f).key + ':' + ci && bandCmdDef(cmd); as cdef) {
                        <div class="bai-body">
                          <pc-command-fields [def]="cdef" [command]="cmd" (commandChange)="setNestedCmd($any(f).key, ci, $event)" [slotKind]="$any(f).commandKind" [profiles]="profiles()" [colorLights]="colorLights()" [templateContext]="templateContext()"></pc-command-fields>
                        </div>
                      }
                    </div>
                  }
                </div>
              }
              <pc-command-picker [kind]="$any(f).commandKind" triggerLabel="Add action" variant="subtle" (pick)="addNestedCmd($any(f).key, $event)"></pc-command-picker>
            </div>
          }
        }
      
    </ng-template>
    <ng-template #mappingTpl let-only="only">
        <div class="mapping" [class.only]="only">
          <div class="flabel">Input mapping</div>
          <div class="map-row">
            <svg width="150" height="100" viewBox="0 0 150 100">
              <rect x="1" y="1" width="148" height="98" rx="8" fill="var(--input)" stroke="var(--line)"></rect>
              <line x1="18" y1="82" x2="132" y2="82" stroke="var(--raised-line)" stroke-width="1"></line>
              <line x1="18" y1="18" x2="18" y2="82" stroke="var(--raised-line)" stroke-width="1"></line>
              @for (band of curve().dead; track $index) {
                <rect [attr.x]="band.x" y="18" [attr.width]="band.width" height="64" fill="var(--text-1)" opacity="0.05"></rect>
              }
              @if (curve().ghost) {
                <path [attr.d]="curve().ghost" fill="none" stroke="var(--accent-fg)" stroke-width="1.5" opacity="0.3"></path>
              }
              <path [attr.d]="curve().path" fill="none" stroke="var(--accent-fg)" stroke-width="2.5" stroke-linecap="round"></path>
              <circle [attr.cx]="18" [attr.cy]="curve().y0" r="3.5" fill="var(--accent-fg)"></circle>
              <circle [attr.cx]="132" [attr.cy]="curve().y1" r="3.5" fill="var(--accent-fg)"></circle>
              <text x="14" y="95" font-family="monospace" font-size="8" fill="var(--text-3)">start</text>
              <text x="112" y="95" font-family="monospace" font-size="8" fill="var(--text-3)">end</text>
            </svg>
            <div class="map-controls">
              <div class="row-between">
                <span class="rlabel">Invert direction</span>
                <pc-toggle [value]="!!command()['dialParams'].invert" (valueChange)="setDial('invert', $event)"></pc-toggle>
              </div>
              @if (curveLibrary().length) {
                <div>
                  <div class="flabel">Response curve</div>
                  <pc-select title="Response curve of this action" [options]="curveOptions()" [value]="curveChoice()"
                             (valueChange)="setDial('curve', $event || null)"></pc-select>
                </div>
              }
              <div class="map-fields">
                <div class="pc-field">
                  <div class="pc-field-label">Start</div>
                  <input class="pc-field-input" type="number" min="0" max="100"
                         [pcNumber]="startDisplay()" (pcNumberChange)="setStart($event)">
                </div>
                <div class="pc-field">
                  <div class="pc-field-label">End</div>
                  <input class="pc-field-input" type="number" min="0" max="100"
                         [pcNumber]="endDisplay()" (pcNumberChange)="setEnd($event)">
                </div>
              </div>
            </div>
          </div>
        </div>
    </ng-template>
  `,
  styles: [`
    .fields { display: flex; flex-direction: column; gap: 16px; }
    .field-block { display: flex; flex-direction: column; }
    .flabel { font-size: 11.5px; color: var(--text-2); margin-bottom: 8px; }
    .row-between { display: flex; align-items: center; justify-content: space-between; }
    .step-group { display: flex; flex-direction: column; gap: 12px; }
    .step-group.divided { border-top: 1px solid var(--line); padding-top: 14px; margin-top: 4px; }
    .group-head { position: relative; display: flex; align-items: center; height: 14px; }
    .group-head .micro-label { margin: 0; padding: 0; }
    .group-grid { display: grid; gap: 12px; }
    .group-grid > .toggle-row { grid-column: 1 / -1; }
    .help { display: inline-flex; margin-left: 6px; color: var(--text-3); cursor: help; outline: none; }
    .help:hover, .help:focus-visible { color: var(--text-2); }
    .help-label { position: relative; display: inline-flex; align-items: center; }
    .help-label .help { margin-left: 6px; }
    .tip { position: absolute; top: 22px; left: 0; width: 320px; box-sizing: border-box; padding: 10px 12px; z-index: 20;
      font-size: 12.5px; line-height: 1.5; color: var(--text-2); background: var(--popover); border: 1px solid var(--raised-line);
      border-radius: var(--r-md); box-shadow: var(--sh-menu); }
    .preview { margin-top: 4px; font-size: 11.5px; color: var(--text-3); display: flex; gap: 6px; align-items: baseline; min-width: 0; }
    .preview .plabel { text-transform: uppercase; letter-spacing: .04em; font-size: 10px; flex: none; }
    .preview .pval { color: var(--text-soft); font-family: var(--font-mono, monospace); word-break: break-word; }
    .percent-row { display: flex; align-items: center; gap: 12px; }
    .percent-input { width: 72px; flex: none; }
    .rlabel { font-size: 12.5px; color: var(--text-soft); }
    .chips { display: flex; gap: 8px; flex-wrap: wrap; }
    .displays { gap: 10px; }
    .focus-hint { margin-top: 6px; }
    .fhint { color: var(--text-3); margin-left: 4px; }
    textarea.ta { resize: vertical; min-height: 60px; font-family: var(--font-mono, monospace); white-space: pre; }
    .ha-help { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 16px; margin-top: -6px; }
    .ha-link { display: inline-flex; align-items: center; gap: 6px; font-size: 12px; color: var(--accent-fg); text-decoration: none; }
    .ha-link:hover { text-decoration: underline; }
    .ha-hint { flex-basis: 100%; font-size: 11.5px; color: var(--text-3); }
    .ha-hint code { font-family: var(--font-mono, monospace); color: var(--text-2); }
    .mapping { border-top: 1px solid var(--line-hair); padding-top: 16px; }
    .mapping.only { border-top: none; padding-top: 0; }
    .map-row { display: flex; gap: 18px; align-items: flex-start; }
    .map-controls { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 11px; padding-top: 8px; }
    .map-fields { display: flex; gap: 8px; }
    .map-fields .pc-field { flex: 1; }
    .no-fields { font-size: 12.5px; color: var(--text-3); }
    .bands { display: flex; flex-direction: column; gap: 12px; }
    .bands-hint { font-size: 11.5px; color: var(--text-2); line-height: 1.45; }
    .gnome-hint { margin-bottom: 10px; }
    .bands-hint.warn { color: var(--warn-text); }
    .band { display: flex; flex-direction: column; gap: 12px; padding: 12px; border: 1px solid var(--line-hair); border-radius: 10px; background: var(--surface-1); }
    .band-head { display: flex; align-items: center; gap: 10px; }
    .band-no { display: inline-flex; align-items: center; justify-content: center; width: 20px; height: 20px; border-radius: 6px; font-size: 11.5px; font-weight: 600; color: #000; flex: none; }
    .band-range { font-family: var(--font-mono, monospace); font-size: 11.5px; color: var(--text-2); }
    .band-action-label { flex: 1; font-size: 12px; color: var(--text-soft); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .band-del { background: none; border: none; color: var(--text-3); cursor: pointer; padding: 2px; display: inline-flex; }
    .band-del:hover { color: var(--danger); }
    .band-grid { display: flex; gap: 8px; }
    .band-grid .pc-field { flex: 1; }
    .band-actions { display: flex; flex-direction: column; gap: 8px; margin-bottom: 10px; }
    .band-action-item { border: 1px solid var(--line); border-radius: 8px; background: var(--raised); overflow: hidden; }
    .band-action-item.expanded { border-color: var(--accent-fg); }
    .bai-head { display: flex; align-items: center; gap: 9px; padding: 10px 12px; cursor: pointer; }
    .bai-icon { color: var(--accent-fg); flex: none; }
    .bai-name { flex: 1; font-size: 13px; font-weight: 500; color: var(--text-1); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .bai-chev { color: var(--text-3); flex: none; }
    .bai-del { background: none; border: none; color: var(--text-3); cursor: pointer; padding: 2px; display: inline-flex; flex: none; }
    .bai-del:hover { color: var(--danger); }
    .bai-body { padding: 12px; border-top: 1px solid var(--line-hair); background: var(--surface-1); }
    .add-band { display: inline-flex; align-items: center; gap: 6px; align-self: flex-start; }
    .pc-chip.drag { cursor: grab; gap: 5px; }
    .pc-chip.drag .grip { color: var(--text-3); flex: none; margin-right: -1px; }
    .pc-chip.drag.cdk-drag-dragging { cursor: grabbing; }
    .cdk-drag-preview { cursor: grabbing; box-shadow: 0 4px 14px var(--shade); }
    .cdk-drag-placeholder { opacity: .35; }
    .chips.cdk-drop-list-dragging .pc-chip:not(.cdk-drag-placeholder) { transition: transform 180ms cubic-bezier(0,0,.2,1); }
  `],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class CommandFieldsComponent {
  readonly data = inject(IntegrationDataService);
  readonly gnomeFocus = inject(GnomeFocusService);

  readonly def = input.required<CommandDef>();
  readonly command = model.required<Cmd>();
  /** Show only the input mapping (graph, invert, start/end): the control page opens it in a popup from the action's
   *  mapping preview. */
  readonly mappingOnly = input<boolean>(false);
  readonly showMapping = input<boolean>(false);
  /** The control's response curve, so the mapping graph plots the shape the dial actually applies. */
  readonly responseCurve = input<CurveDefinition | null>(null);
  /** The curves the action can use in place of the control's; without any the choice stays out (not on a control's dial). */
  readonly curveLibrary = input<CurveDefinition[]>([]);
  /** The control's trim range, which bounds what that shape produces. */
  readonly trim = input<TrimRange | null>(null);
  readonly profiles = input<string[]>([]);
  /**
   * The control sends steps (a jog wheel): an action with a level gets its change per step instead of the input
   * mapping, one with a value of its own its range and step, and a stepped switch steps through its positions.
   */
  readonly steps = input<boolean>(false);
  /** The device has colored lights, so a Stepped switch position can show a color of its own. */
  readonly colorLights = input<boolean>(true);
  /** The command is a press action of a control whose light shows the state of that action. */
  readonly followedByLight = input<boolean>(false);
  /** The (?) whose explanation shows. */
  readonly helpOpen = signal<string | null>(null);
  /** The kind of slot the command sits in, so a field meant for the other kind stays out; null shows every field. */
  readonly slotKind = input<CommandKind | null>(null);
  /** The control this command belongs to, so template fields offer its variables and preview against it. */
  readonly templateContext = input<TemplateContext | null>(null);
  /** The control's context plus this command's own value mapping, which {{ value }} goes through. */
  readonly fieldTemplateContext = computed<TemplateContext | null>(() => {
    const cmd = this.command();
    return { ...(this.templateContext() ?? {}), min: cmd['min'] ?? null, max: cmd['max'] ?? null, formula: cmd['formula'] ?? null, curve: cmd['dialParams']?.curve ?? null };
  });

  readonly appsOpen = model<string | null>(null);

  private readonly deviceState = inject(DeviceStateService);
  /** The dials and sliders of the device this command's control is on. */
  private readonly analogInputs = computed(() => {
    const serial = this.templateContext()?.serial;
    return (serial ? this.deviceState.devices()[serial]?.descriptor?.analogInputs : null) ?? [];
  });

  /** Whether the field can mean this control itself: a field that needs a dial can't on a button without one. */
  private canBeOwn(field: { dial?: boolean }): boolean {
    const own = this.templateContext()?.control;
    return !field.dial || own == null || this.analogInputs().some(a => a.index === own);
  }

  controlValue(field: { key: string; dial?: boolean }): number | null {
    const value = this.val(field.key) ?? -1;
    return value < 0 && !this.canBeOwn(field) ? null : value;
  }

  /** Whether the dial chosen under `key` turns in steps, without a position of its own. */
  private dialSendsSteps(key: string): boolean {
    const chosen = this.val(key) ?? -1;
    const index = chosen < 0 ? this.templateContext()?.control : chosen;
    const serial = this.templateContext()?.serial;
    return !!serial && !!this.deviceState.devices()[serial]?.descriptor?.layout?.items.some(i => i.index === index && i.steps);
  }

  controlOpts(field: { defaultLabel: string; dial?: boolean }): SelectOption<number>[] {
    return [...(this.canBeOwn(field) ? [{ value: -1, label: field.defaultLabel }] : []), ...this.analogInputs().map(a => ({ value: a.index, label: a.label }))];
  }

  readonly muteOpts: SelectOption[] = [
    { value: 'toggle', label: 'Toggle' }, { value: 'mute', label: 'Mute' }, { value: 'unmute', label: 'Unmute' },
  ];
  readonly volumeMuteModes: SegmentOption<VolumeMute>[] = [
    { value: 'leave', label: 'Leave alone' }, { value: 'unmute', label: 'Unmute on change' }, { value: 'atZero', label: 'Mute at 0' },
  ];
  readonly keyModes = [{ value: 'KEY', label: 'Key combo' }, { value: 'TEXT', label: 'Type text' }];
  /** Rendered literally in the help text (interpolating a string avoids Angular parsing the braces). */
  readonly valueToken = '{{ value }}';

  // An action with no Home Assistant server chosen yet gets the first one that is on, which is the one the
  // backend uses for it, so single-server setups never have to pick.
  private readonly _haAutoServer = effect(() => {
    if (this.def().integration !== 'homeassistant') return;
    const servers = (this.data.haServers.value() ?? []).filter(s => s.enabled);
    if (!this.command()['server'] && servers.length) {
      this.set('server', servers[0].id);
    }
  });

  // A saved target that is an installed app shows as that app, so the list is needed as soon as the editor is.
  private readonly _installedApps = effect(() => {
    if (this.def().fields.some(f => f.kind === 'open-or-focus')) this.data.wantInstalledApps();
  });

  /** The entities of the action's server, read only where a light can follow one. */
  private readonly haEntities = safeResource(httpResource<HomeAssistantEntityDto[]>(() => {
    if (!this.followedByLight() || !this.def().fields.some(f => f.kind === 'ha-light')) return undefined;
    return '/api/homeassistant/entities?server=' + encodeURIComponent(this.command()['server'] ?? '');
  }));

  /** What the light can follow: by itself what a toggle switches (as the backend decides), or an entity that is on or off. */
  readonly haLightOptions = computed<SelectOption[]>(() => {
    const toggled = toggledEntity(this.command()['action']);
    const entities = (this.haEntities.value() ?? []).filter(e => HA_ON_OFF.has(e.id.split('.')[0]));
    const options: SelectOption[] = [
      { value: '', label: toggled ? `What it switches — ${toggled}` : 'Nothing: on while pressed' },
      ...entities.map(e => ({ value: e.id, label: e.name === e.id ? e.id : `${e.name} — ${e.id}` })),
    ];
    return options;
  });

  /** Follows the MCP Deck while its actions can be picked, so one just put there in Stream Deck shows up by itself. */
  private readonly _streamDeckPoll = effect(onCleanup => {
    if (!this.def().fields.some(f => f.kind === 'streamdeck-action')) return;
    untracked(() => this.data.refreshStreamDeck());
    const timer = setInterval(() => this.data.refreshStreamDeck(), 2000);
    onCleanup(() => clearInterval(timer));
  });

  /** The actions on the MCP Deck, then the chosen one by its stored name while it is not among them. */
  readonly streamDeckOptions = computed<SelectOption[]>(() => {
    const actions = this.data.streamDeckActions();
    const chosen = this.command()['actionId'];
    const options: SelectOption[] = actions.map(a => ({ value: a.id, label: a.name, hint: a.position, icon: a.picture }));
    return !chosen || actions.some(a => a.id === chosen) ? options
      : [...options, { value: chosen, label: this.command()['actionName'] || 'Stream Deck action' }];
  });

  /** The chosen action as it is on the deck now. */
  readonly streamDeckAction = computed(() => this.data.streamDeck.value()?.actions.find(a => a.id === this.command()['actionId']));

  /** What to do next in Stream Deck before an action can be picked or pressed; null when nothing. */
  readonly streamDeckHint = computed<string | null>(() => {
    const next = this.data.streamDeckNextStep();
    const chosen = this.command()['actionId'];
    if (next || !chosen || !this.data.streamDeckConnected() || this.streamDeckAction()) return next || this.streamDeckAction()?.description || null;
    return 'This action was taken off the MCP Deck. Choose another, or put it back in Stream Deck.';
  });

  setStreamDeckAction(id: string): void {
    const name = this.streamDeckOptions().find(o => o.value === id)?.label ?? '';
    this.command.update(c => ({ ...c, actionId: id, actionName: name }));
  }

  /** The selected server's Developer Tools → Actions page (the first one that is on when none is chosen), or null. */
  readonly haBuildUrl = computed<string | null>(() => {
    const servers = (this.data.haServers.value() ?? []).filter(s => s.enabled);
    const sel = this.command()['server'];
    const srv = sel ? servers.find(s => s.id === sel) : servers[0];
    if (!srv?.url) return null;
    return srv.url.replace(/\/+$/, '') + '/config/developer-tools/action';
  });

  /**
   * Fields whose optional `showWhen` condition (another field equals a value) is met and that belong to this slot, and
   * to a control that sends steps or one that does not.
   */
  visibleFields(): FieldDef[] {
    const slot = this.slotKind();
    const steps = this.steps();
    return this.def().fields.filter(f => {
      const w = (f as any).showWhen as { key: string; equals: string } | undefined;
      return (!w || this.val(w.key) === w.equals) && (!f.slot || !slot || f.slot === slot) && (f.steps === undefined || f.steps === steps)
        && (!f.positionOf || !this.dialSendsSteps(f.positionOf)) && (!f.stepsOf || this.dialSendsSteps(f.stepsOf))
        && (f.kind !== 'ha-light' || this.followedByLight());
    });
  }

  /** The visible fields in their groups: those before the first group heading have none. */
  fieldGroups(): { head: Extract<FieldDef, { kind: 'group' }> | null; cols: number; fields: FieldDef[] }[] {
    const groups: { head: Extract<FieldDef, { kind: 'group' }> | null; cols: number; fields: FieldDef[] }[] = [{ head: null, cols: 1, fields: [] }];
    for (const f of this.visibleFields()) {
      if (f.kind === 'group') groups.push({ head: f, cols: f.cols ?? 1, fields: [] });
      else groups[groups.length - 1].fields.push(f);
    }
    return groups.filter(g => g.head || g.fields.length);
  }

  /** Whether the action sets a level, which the input mapping (or, on steps, the change per step) shapes. */
  takesLevel(): boolean {
    return !!this.command()['dialParams'] || 'dialParams' in this.def().buildEmpty();
  }

  /** Whether the action has a change per step of its own, in its own values. */
  hasOwnStep(): boolean {
    return this.def().fields.some(f => (f as any).key === 'stepValue');
  }

  /** An empty number field shows what the backend uses: the change per step is a fiftieth of the range. */
  numberPlaceholder(key: string): string {
    if (key !== 'stepValue') return '';
    const step = Math.abs((this.val('max') ?? 100) - (this.val('min') ?? 0)) / 50;
    return formatNumber(step);
  }

  stepPercent(): number {
    return this.command()['dialParams']?.step ?? 2;
  }

  round(v: number): number {
    return Math.round(v);
  }

  // ── NOW: the value an action with a value of its own reads, or on a control that sends steps goes on from ──

  private readonly http = inject(HttpClient);
  private readonly stepNow = signal<StepNowDto | null>(null);
  /** The field that shows NOW, which says where the action reads and what it sends to; on a control with a position once it reads somewhere. */
  readonly nowField = computed(() => {
    const field = this.def().fields.find(f => f.kind === 'text' && f.now) as Extract<FieldDef, { kind: 'text' }> | undefined;
    return field?.now && (this.steps() || readingKey(field.now.reading, this.command())) ? field : undefined;
  });

  readonly nowText = computed(() => {
    const now = this.stepNow();
    if (!now) return '…';
    if (now.received) return now.value == null ? 'nothing received yet' : formatNumber(now.value);
    return now.value == null ? 'nothing sent yet' : formatNumber(now.value) + ' (the last value sent)';
  });

  private readonly _nowPoll = effect(onCleanup => {
    const field = this.nowField();
    const ctx = this.templateContext();
    if (!field?.now || !ctx?.serial || ctx.control == null) return;
    const now = field.now;
    const ask = () => {
      const cmd = this.command();
      const params: Record<string, string> = {
        device: ctx.serial!, control: String(ctx.control), sent: now.reading + '|' + (cmd[now.sent] ?? ''),
        reading: readingKey(now.reading, cmd),
      };
      this.http.get<StepNowDto>('/api/steps/now', { params }).subscribe({ next: r => this.stepNow.set(r), error: () => this.stepNow.set(null) });
    };
    ask();
    const timer = setInterval(ask, 1000);
    onCleanup(() => clearInterval(timer));
  });

  val(key: string): any { return this.command()[key]; }
  /** An app target as shown on its chip. */
  appLabel(ref: string): string { return appRefLabel(ref); }
  asArray(key: string): string[] { const v = this.command()[key]; return Array.isArray(v) ? v : []; }

  /** Adds {@code item} to the list under {@code key}, or takes it out. */
  toggleInArray(key: string, item: string, on: boolean): void {
    const rest = this.asArray(key).filter(x => x !== item);
    this.set(key, on ? [...rest, item] : rest);
  }

  /** The connected monitors, then any chosen one that is not connected now (by its stored id), so it can be unchosen. */
  displayOptions(chosen: string[], use: 'power' | 'brightness'): { id: string; name: string }[] {
    const connected = (use === 'power' ? this.data.displays : this.data.brightnessDisplays).value() ?? [];
    const missing = chosen.filter(id => !connected.some(d => d.id === id)).map(id => ({ id, name: id }));
    return [...connected, ...missing];
  }

  /**
   * Tab types a tab into the text being composed, so a typed sequence can contain one.
   * Shift+Tab still moves focus, which is how you leave the field from the keyboard.
   */
  onTypeTextKey(ev: KeyboardEvent): void {
    if (ev.key !== 'Tab' || ev.shiftKey || ev.ctrlKey || ev.altKey || ev.metaKey) return;
    ev.preventDefault();
    const el = ev.target as HTMLTextAreaElement;
    const start = el.selectionStart, end = el.selectionEnd;
    el.value = el.value.slice(0, start) + '\t' + el.value.slice(end);
    el.selectionStart = el.selectionEnd = start + 1;
    this.set('text', el.value);
  }

  set(key: string, value: any): void {
    this.command.update(c => ({ ...c, [key]: value, ...this.followingRead(c, key, value) }));
  }

  /**
   * On a control that sends steps the field where an action reads is filled in from what it sends to while it is
   * empty or still the same: OSC reads the address it sends to, Home Assistant the entity of the pasted action.
   */
  private followingRead(c: Cmd, key: string, value: any): Cmd {
    if (!this.steps()) return {};
    if (key === 'address' && this.def().fields.some(f => (f as any).key === 'readAddress')) {
      return !c['readAddress'] || c['readAddress'] === c['address'] ? { readAddress: value } : {};
    }
    if (key === 'action' && this.def().fields.some(f => (f as any).key === 'readEntity')) {
      const before = entityOf(c['action']);
      return !c['readEntity'] || c['readEntity'] === before ? { readEntity: entityOf(value) ?? c['readEntity'] ?? '' } : {};
    }
    return {};
  }
  setDial(key: string, value: any): void {
    this.command.update(c => ({ ...c, dialParams: { ...(c['dialParams'] ?? {}), [key]: value } }));
  }
  /** What the volume does to the mute; muting at 0 counts whatever the unmute switch says, as in the backend. */
  volumeMute(unmuteKey: string): VolumeMute {
    if (this.val('muteAtZero')) return 'atZero';
    return this.val(unmuteKey) ? 'unmute' : 'leave';
  }
  setVolumeMute(unmuteKey: string, mode: VolumeMute): void {
    this.command.update(c => ({ ...c, [unmuteKey]: mode !== 'leave', muteAtZero: mode === 'atZero' }));
  }
  removeFromArray(key: string, item: string): void {
    this.set(key, this.asArray(key).filter(x => x !== item));
  }
  /** Reorder the app list by drag — order is meaningful (e.g. media targeting picks the first running app). */
  reorder(key: string, ev: CdkDragDrop<string[]>): void {
    const list = [...this.asArray(key)];
    moveItemInArray(list, ev.previousIndex, ev.currentIndex);
    this.set(key, list);
  }

  liveOptions(source: LiveSource): SelectOption[] {
    switch (source) {
      case 'obs-scenes': return strOpts(this.data.obsScenes.value());
      case 'obs-sources': return strOpts(this.data.obsSources.value());
      case 'vm-advanced': return vmOpts(this.data.vmAdvanced.value());
      case 'vm-advanced-buttons': return vmOpts(this.data.vmAdvancedButtons.value());
      case 'vm-indices': return this.vmIndexOptions();
      case 'wl-channels': return wlOpts(this.data.wlChannels());
      case 'wl-inputs': return wlOpts(this.data.wlInputs());
      case 'wl-mixes': return wlOpts(this.data.wlMixes());
      case 'wl-outputs': return wlOpts(this.data.wlOutputs());
      case 'discord-users': return (this.data.discordUsers.value() ?? []).map(u => ({
        value: u.username, label: u.inVoice ? `${u.displayName} (in call)` : u.displayName,
      }));
      case 'discord-channels': return (this.data.discordChannels.value() ?? []).map(c => ({
        value: c.id, label: c.guildName ? `${c.name} — ${c.guildName}` : c.name,
      }));
      case 'discord-mute-targets': return [{ value: 'self', label: 'Self (your mic)' }, ...this.discordUserOpts()];
      case 'discord-volume-targets': return [
        { value: 'mic', label: 'Your mic' }, { value: 'output', label: 'Your output' }, ...this.discordUserOpts(),
      ];
      case 'profiles': return this.profiles().map(p => ({ value: p, label: p }));
      case 'banks': return this.bankOpts();
      case 'virtual-devices': return [
        { value: '', label: this.data.virtualDevices().length ? `First one (${this.data.virtualDevices()[0].name})` : 'First one' },
        ...this.data.virtualDevices().map(d => ({ value: d.serial, label: d.name })),
      ];
      case 'ha-servers': return (this.data.haServers.value() ?? []).map(s => ({ value: s.id, label: s.enabled ? s.name : `${s.name} (off)` }));
      default: return [];
    }
  }

  /** A step through the profile's banks, or one of them by name: the active profile's, then the base layer's. */
  private bankOpts(): SelectOption[] {
    const context = this.templateContext();
    const snap = context?.serial ? this.deviceState.devices()[context.serial] : undefined;
    const names: string[] = [];
    for (const name of [...(snap?.currentProfileSnapshot?.bankOrder ?? []), ...(snap?.baseLayerSnapshot?.bankOrder ?? [])]) {
      if (!names.some(n => n.toLowerCase() === name.toLowerCase())) names.push(name);
    }
    const current = this.val('bank') as string | undefined;
    const known = !current || current === 'next' || current === 'previous' || names.some(n => n.toLowerCase() === current.toLowerCase());
    return [
      { value: 'next', label: 'Next bank' },
      { value: 'previous', label: 'Previous bank' },
      ...names.map(name => ({ value: name, label: name })),
      ...(known ? [] : [{ value: current, label: current === 'first' ? 'First bank' : current }]),
    ];
  }

  /** The strips or buses (per the command's `ct`) by 0-based index, named as Voicemeeter labels them when connected. */
  private vmIndexOptions(): SelectOption[] {
    const bus = this.val('ct') === 'BUS';
    const prefix = bus ? 'Output ' : 'Input ';
    const names = (this.data.vmAdvanced.value() ?? []).filter(g => g.name.startsWith(prefix)).map(g => g.name);
    const count = Math.max(names.length || VM_MAX_STRIPS, (this.val('index') ?? 0) + 1);
    return Array.from({ length: count }, (_, i) => ({ value: i as any, label: names[i] ?? prefix + (i + 1) }));
  }

  /** User targets ordered friends-first (by name), then everyone else (by name) — appended after the fixed options. */
  private discordUserOpts(): SelectOption[] {
    const byName = (a: { displayName: string }, b: { displayName: string }) => a.displayName.localeCompare(b.displayName);
    const users = this.data.discordUsers.value() ?? [];
    const friends = users.filter(u => u.friend).sort(byName);
    const others = users.filter(u => !u.friend).sort(byName);
    return [...friends, ...others].map(u => ({
      value: u.username, label: u.inVoice ? `${u.displayName} (in call)` : u.displayName,
    }));
  }

  // ── Wave Link target: id1's list (and its label) follow the chosen commandType.
  //    Mix additionally needs a mix (id2), handled in the template. Channel/Input/Output use id1 only.
  wlPrimarySource(): LiveSource {
    switch (this.val('commandType')) {
      case 'Input': return 'wl-inputs';
      case 'Output': return 'wl-outputs';
      case 'MixMaster': return 'wl-mixes';
      default: return 'wl-channels';   // Channel and Mix both pick a channel first
    }
  }
  wlPrimaryLabel(): string {
    switch (this.val('commandType')) {
      case 'Input': return 'Input';
      case 'Output': return 'Output';
      case 'MixMaster': return 'Master Mix';
      default: return 'Channel';
    }
  }

  private devicesFor(filter: DeviceField['filter']): NamedDevice[] {
    const res = filter === 'output' ? this.data.outputDevices : filter === 'input' ? this.data.inputDevices : this.data.audioDevices;
    return res.value() ?? [];
  }

  deviceOptions(f: DeviceField, current?: any): SelectOption[] {
    const opts = deviceSelectOptions(this.devicesFor(f.filter), current, f.nameKey ? this.val(f.nameKey) : undefined);
    // For commands where a blank device means "use the default device", make that explicitly selectable.
    const microphone = f.defaultInput ? [{ value: DEFAULT_INPUT, label: DEFAULT_INPUT_LABEL }] : [];
    const output = f.defaultOutput ? [{ value: DEFAULT_OUTPUT, label: DEFAULT_OUTPUT_LABEL }] : [];
    return f.defaultLabel ? [{ value: '', label: f.defaultLabel }, ...output, ...microphone, ...opts] : opts;
  }

  /** Typed text is stored as it is and gets no name: the backend matches it on part of a device name. */
  setDevice(f: DeviceField, value: string): void {
    if (!f.nameKey || value === this.val(f.key)) {
      this.set(f.key, value);
      return;
    }
    const nameKey = f.nameKey;
    const device = this.devicesFor(f.filter).find(d => d.id === value);
    this.command.update(c => ({ ...c, [f.key]: value, [nameKey]: device?.name ?? '' }));
  }

  // ── input mapping (Start/End as displayed positions 0..100) ──────────────────
  // Backend stores moveStart (position from bottom) and moveEnd (amount trimmed
  // from the top). The user-facing "End" is the end *position* = 100 - moveEnd,
  // so the default (moveStart 0, moveEnd 0) reads as Start 0 / End 100 = full range.
  readonly startDisplay = computed(() => clamp(this.command()['dialParams']?.moveStart ?? 0));
  readonly endDisplay = computed(() => clamp(100 - (this.command()['dialParams']?.moveEnd ?? 0)));

  setStart(v: number): void { this.setDial('moveStart', clamp(v)); }
  setEnd(v: number): void { this.setDial('moveEnd', clamp(100 - clamp(v))); }

  // Transfer curve on the 150x100 graph (x 18..132, y 82(0%)..24(100%)), via the shared mapping math.
  readonly curve = computed(() =>
    mappingCurve(this.command()['dialParams'], { x0: 18, x1: 132, yBottom: 82, yTop: 24 }, this.ownCurve(), this.trim()));

  /** The curve this action goes through. */
  private readonly ownCurve = computed(() => actionCurve(this.command()['dialParams'], this.responseCurve(), this.curveLibrary()));
  readonly curveOptions = computed<SelectOption[]>(() => [
    { value: '', label: 'Same as the control', hint: this.responseCurve()?.name },
    ...this.curveLibrary().map(c => ({ value: c.id, label: c.name || c.id })),
  ]);
  /** The chosen curve; the control's when the action has none of its own. */
  readonly curveChoice = computed(() => this.command()['dialParams']?.curve ? this.ownCurve()?.id ?? '' : '');

  // ── stepped-switch bands ─────────────────────────────────────────────────────
  // Each band holds a Commands list ({ commands: [...], type }); a position can run any number of
  // button-kind actions on entry, chosen through the shared CommandPickerComponent (same categorized +
  // filterable menu as the control page) and edited inline, mirroring the control page's action list.
  private readonly bandPalette = ['#FF3B30', '#34C759', '#0A84FF', '#FFD60A', '#AF52DE', '#FF9F0A', '#5AC8FA', '#FF2D55'];

  /** Which band action's editor is expanded, keyed "{bandIndex}:{cmdIndex}"; null = all collapsed. */
  readonly bandExpanded = model<string | null>(null);

  bands(): any[] { const b = this.command()['bands']; return Array.isArray(b) ? b : []; }
  bandCmds(b: any): Cmd[] { const c = b?.commands?.commands; return Array.isArray(c) ? c : []; }
  bandCmdDef(cmd: Cmd): CommandDef | undefined { const t = cmd?.['_type']; return t ? COMMAND_BY_TYPE.get(t) : undefined; }
  bandCmdLabel(cmd: Cmd): string { return commandTitle(cmd, this.data); }
  bandCmdIcon(cmd: Cmd): IconName { return commandIcon(cmd) ?? 'zap'; }
  bandKey(bandIdx: number, cmdIdx: number): string { return bandIdx + ':' + cmdIdx; }

  bandSummary(b: any): string {
    const n = this.bandCmds(b).length;
    return n === 0 ? 'No actions' : n === 1 ? this.bandCmdLabel(this.bandCmds(b)[0]) : n + ' actions';
  }

  toggleBandAction(bandIdx: number, cmdIdx: number): void {
    const key = this.bandKey(bandIdx, cmdIdx);
    this.bandExpanded.set(this.bandExpanded() === key ? null : key);
  }

  private updateBand(i: number, patch: Record<string, any>): void {
    const bands = this.bands().map((b, k) => k === i ? { ...b, ...patch } : b);
    this.set('bands', bands);
  }

  private setBandCmds(i: number, cmds: Cmd[]): void {
    const type = this.bands()[i]?.commands?.type ?? 'allAtOnce';
    this.updateBand(i, { commands: { commands: cmds, type } });
  }

  setBand(i: number, key: 'start' | 'end' | 'color', value: any): void {
    this.updateBand(i, { [key]: key === 'color' ? value : clamp(value) });
  }

  /** A band's color shows on the control's light while it is selected, over the light's own mode; without one the
   *  light keeps its own mode. Switching it on brings back the band's palette color. */
  setBandColorOn(i: number, on: boolean): void {
    this.updateBand(i, { color: on ? this.bandPalette[i % this.bandPalette.length] : '' });
  }

  removeBand(i: number): void {
    this.set('bands', this.bands().filter((_, k) => k !== i));
  }

  addBand(): void {
    const bands = this.bands();
    const last = bands[bands.length - 1];
    // Contiguous, consistent-width positions: 0–33, 33–66, 66–100, … (snap the final one to 100).
    const start = last ? clamp(last.end) : 0;
    const end = start + 33 >= 100 - 33 ? 100 : start + 33;
    const color = this.bandPalette[bands.length % this.bandPalette.length];
    this.set('bands', [...bands, { start, end, color, commands: { commands: [], type: 'allAtOnce' } }]);
  }

  /** Append a fresh instance of the chosen command type to band i's actions, and expand it for editing. */
  addBandCmd(i: number, def: CommandDef): void {
    const cmds = [...this.bandCmds(this.bands()[i]), def.buildEmpty() as Cmd];
    this.setBandCmds(i, cmds);
    this.bandExpanded.set(this.bandKey(i, cmds.length - 1));
  }

  removeBandCmd(i: number, j: number): void {
    this.setBandCmds(i, this.bandCmds(this.bands()[i]).filter((_, k) => k !== j));
  }

  setBandCmd(i: number, j: number, cmd: Cmd): void {
    this.setBandCmds(i, this.bandCmds(this.bands()[i]).map((c, k) => k === j ? cmd : c));
  }

  // ── per-step actions ───────────────────────────────────────────────────────
  // Same nested action list as a band, once for each direction.
  readonly stepSides = [
    { key: 'up' as const, label: 'Actions per step up' },
    { key: 'down' as const, label: 'Actions per step down' },
  ];

  // ── nested action lists ────────────────────────────────────────────────────
  // A Commands value ({ commands: [...], type }) under `key`: the per-step sides and "Run dial actions at a level"'s actions.
  // Expansion shares bandExpanded keyed "{key}:{cmdIndex}".
  nestedCmds(key: string): Cmd[] { const c = this.command()[key]?.commands; return Array.isArray(c) ? c : []; }

  private setNestedCmds(key: string, cmds: Cmd[]): void {
    this.set(key, { commands: cmds, type: this.command()[key]?.type ?? 'allAtOnce' });
  }

  toggleNestedCmd(key: string, cmdIdx: number): void {
    const k = key + ':' + cmdIdx;
    this.bandExpanded.set(this.bandExpanded() === k ? null : k);
  }

  addNestedCmd(key: string, def: CommandDef): void {
    const cmds = [...this.nestedCmds(key), def.buildEmpty() as Cmd];
    this.setNestedCmds(key, cmds);
    this.bandExpanded.set(key + ':' + (cmds.length - 1));
  }

  removeNestedCmd(key: string, j: number): void {
    this.setNestedCmds(key, this.nestedCmds(key).filter((_, k) => k !== j));
  }

  setNestedCmd(key: string, j: number, cmd: Cmd): void {
    this.setNestedCmds(key, this.nestedCmds(key).map((c, k) => k === j ? cmd : c));
  }

  // ── Open app, file or website ──────────────────────────────────────────────
  /** What "Open" offers: the installed apps (opened by their shortcut, desktop entry or bundle), then the running ones. */
  readonly openTargets = computed<PickerItem[]>(() => {
    const installed = (this.data.installedApps.value() ?? [])
      .map(a => ({ key: a.target, label: a.name, icon: a.icon ?? null, group: 'Installed apps' }));
    // A running app that is also installed is listed once, under Installed apps.
    const seen = new Set((this.data.installedApps.value() ?? []).map(a => exeName(a.exe)));
    const running: PickerItem[] = [];
    for (const p of this.data.processes.value() ?? []) {
      // A Store app's program can't be started directly; it is listed under Installed apps instead.
      if (!p.path || seen.has(exeName(p.path)) || /[\\/]WindowsApps[\\/]/i.test(p.path)) continue;
      seen.add(exeName(p.path));
      running.push({ key: p.path, label: p.name, icon: p.icon ?? null, group: 'Running apps' });
    }
    running.sort((a, b) => a.label.localeCompare(b.label));
    return [...installed, ...running];
  });

  loadOpenTargets(): void {
    this.data.loadInstalledApps();
    this.data.refreshProcesses();
  }

  /** The app whose window a target brings to the front: a listed app's, else the executable the path names. */
  private focusAppOf(shortcut: string | null | undefined): string | null {
    const target = (shortcut ?? '').trim().toLowerCase();
    if (!target) return null;
    const app = (this.data.installedApps.value() ?? []).find(a => a.target.toLowerCase() === target);
    if (app) return app.exe;
    const running = (this.data.processes.value() ?? []).find(p => p.path?.toLowerCase() === target);
    return running?.name || defaultFocusApp(shortcut);
  }

  readonly openModes = [{ value: 'app', label: 'App' }, { value: 'website', label: 'Website' }, { value: 'file', label: 'File or folder' }];
  /**
   * The kind the user picked, with the target typed since: it holds only while the target is still that one (this editor
   * is reused for other actions). Otherwise the kind the saved target looks like.
   */
  private readonly pickedOpenMode = signal<{ mode: OpenMode; target: string } | null>(null);
  readonly openMode = computed<OpenMode>(() => {
    const picked = this.pickedOpenMode();
    const target = this.val('shortcut') ?? '';
    return picked && picked.target === target ? picked.mode : this.openModeOf(target, !!this.val('focusIfRunning') || !!this.val('leaveIfRunning'));
  });

  /** Sets a typed target, keeping the kind it was typed under. */
  setTarget(target: string): void {
    this.pickedOpenMode.set({ mode: this.openMode(), target });
    this.set('shortcut', target);
  }

  private openModeOf(shortcut: string | null | undefined, focus: boolean): OpenMode {
    const target = (shortcut ?? '').trim();
    if (!target || focus || this.openTargets().some(o => o.key === target) || /\.(exe|lnk|desktop|app)$/i.test(target) || /^shell:AppsFolder\\/i.test(target)) return 'app';
    return /^[a-z][a-z0-9+.-]*:/i.test(target) && !/^[a-z]:[\\/]/i.test(target) || /^www\./i.test(target) ? 'website' : 'file';
  }

  /** Switching kind starts over: the target and the window options belong to one kind. A running app comes to the front, as in a new action. */
  setOpenMode(value: string | undefined): void {
    const mode = value as OpenMode;
    if (!mode || mode === this.openMode()) return;
    this.pickedOpenMode.set({ mode, target: '' });
    this.command.update(c => ({ ...c, shortcut: '', focusApp: '', focusIfRunning: mode === 'app', minimizeIfFocused: false, leaveIfRunning: false, program: '' }));
  }

  /** The picked app, by the name people know it by. */
  readonly appName = computed(() => {
    const target = (this.val('shortcut') ?? '').trim();
    const listed = this.openTargets().find(o => o.key === target);
    if (listed) return listed.label;
    return target ? stripExe(target) : 'the app';
  });

  /** Picks the app; its window is the one a press brings to the front. */
  pickApp(shortcut: string): void {
    this.pickedOpenMode.set({ mode: 'app', target: shortcut });
    this.command.update(c => ({ ...c, shortcut, focusApp: this.focusAppOf(shortcut) ?? '', program: this.programOf(shortcut) }));
  }

  /** The program a listed app runs as, which can differ from what its windows go by. */
  private programOf(shortcut: string | null | undefined): string {
    const target = (shortcut ?? '').trim().toLowerCase();
    return target && (this.data.installedApps.value() ?? []).find(a => a.target.toLowerCase() === target)?.program || this.focusAppOf(shortcut) || '';
  }

  readonly runningModes: SegmentOption<RunningMode>[] = [{ value: 'start', label: 'Start again' }, { value: 'front', label: 'Bring to front' }, { value: 'leave', label: 'Do nothing' }];
  readonly runningMode = computed<RunningMode>(() => this.val('focusIfRunning') ? 'front' : this.val('leaveIfRunning') ? 'leave' : 'start');
  readonly runningHint = computed(() => ({
    start: `A press always starts ${this.appName()}, also when it already runs.`,
    front: `While ${this.appName()} runs, a press brings its window to the front.`,
    leave: `A press starts ${this.appName()} only when it isn't running yet, also in the background.`,
  })[this.runningMode()]);

  setRunningMode(mode: RunningMode): void {
    this.command.update(c => ({
      ...c, focusIfRunning: mode === 'front', leaveIfRunning: mode === 'leave', focusApp: this.focusAppOf(c['shortcut']) ?? '', program: this.programOf(c['shortcut']),
      ...(mode === 'front' ? {} : { minimizeIfFocused: false }),
    }));
  }

  readonly endModes: SegmentOption<boolean>[] = [{ value: true, label: 'Apps you choose' }, { value: false, label: 'The app you are working in' }];

  /** A web address without a scheme would open as a file: give it https://. */
  normaliseWebsite(): void {
    const url = (this.val('shortcut') ?? '').trim();
    if (url && !/^[a-z][a-z0-9+.-]*:/i.test(url)) this.setTarget('https://' + url);
  }

  toggleDisabled(f: { enabledWhenReadable?: string }): boolean {
    return !!f.enabledWhenReadable && !this.nestedCmds(f.enabledWhenReadable).some(c => isLevelReadable(c?.['_type']));
  }

}

type OpenMode = 'app' | 'website' | 'file';
type RunningMode = 'start' | 'front' | 'leave';
type VolumeMute = 'leave' | 'unmute' | 'atZero';

/** The file name of a path, lower-cased. */
function exeName(path: string): string {
  return (path.trim().split(/[\\/]/).pop() ?? '').toLowerCase();
}

/** The file name of a path without a trailing `.exe`, case kept. */
function stripExe(path: string): string {
  return (path.trim().split(/[\\/]/).pop() ?? '').replace(/\.exe$/i, '');
}

function clamp(v: number): number { return Math.max(0, Math.min(100, v ?? 0)); }
function strOpts(arr: string[] | undefined): SelectOption[] { return (arr ?? []).map(s => ({ value: s, label: s })); }
function wlOpts(arr: { id: string; name?: string }[]): SelectOption[] { return arr.map(i => ({ value: i.id, label: i.name ?? i.id })); }
/** Potato, the largest Voicemeeter, has 8 strips and 8 buses: the choices while Voicemeeter is not connected. */
const VM_MAX_STRIPS = 8;
function vmOpts(groups: VoiceMeeterParams[] | undefined): SelectOption[] {
  return (groups ?? []).flatMap(g => g.params.map(p => ({ value: p, label: p, group: g.name })));
}

/** What an action on a control that sends steps goes on from now, as /api/steps/now says. */
interface StepNowDto { value: number | null; received: boolean }

/** Where an action reads its current value, as the backend names it; empty when nothing is filled in. */
function readingKey(source: StepReading, cmd: Cmd): string {
  const t = (k: string) => String(cmd[k] ?? '').trim();
  switch (source) {
    case 'mqtt': return t('readTopic') ? 'mqtt:' + t('readTopic') + '\n' + t('readProperty') : '';
    case 'osc': return t('readAddress') ? 'osc:' + t('readAddress') : '';
    case 'ha': return t('readEntity') ? 'ha:' + String(cmd['server'] ?? '') + '\n' + t('readEntity') + '\n' + t('readAttribute') : '';
    case 'http': return t('readUrl') ? 'http:' + t('readUrl') + '\n' + t('readProperty') : '';
  }
}

/** The entity a pasted Home Assistant action is for, or null. */
/** The kinds of Home Assistant entities whose state is on or off, or counts as such (open, playing, home, unlocked). */
const HA_ON_OFF = new Set(['automation', 'binary_sensor', 'cover', 'device_tracker', 'fan', 'group', 'humidifier', 'input_boolean', 'light',
  'lock', 'media_player', 'person', 'remote', 'schedule', 'script', 'siren', 'switch', 'timer', 'update', 'valve']);

/** The one entity a toggle action switches, else null; HaActionYaml.toggledEntity decides for the light itself. */
function toggledEntity(yaml: unknown): string | null {
  const text = String(yaml ?? '');
  if (!/^\s*(?:-\s*)?(?:action|service):\s*["']?\w+\.toggle\b/m.test(text)) return null;
  const inline = /entity_id:[ \t]*\[?[ \t]*["']?(\w+\.\w+)["']?[ \t]*\]?[ \t]*$/m.exec(text);
  if (inline) return inline[1];
  const list = /entity_id:[ \t]*\n((?:[ \t]*-[ \t]*\S+[ \t]*(?:\n|$))+)/.exec(text)?.[1].match(/\w+\.\w+/g);
  return list?.length === 1 ? list[0] : null;
}

function entityOf(yaml: unknown): string | null {
  return /entity_id:\s*\[?\s*["']?([\w.]+)/.exec(String(yaml ?? ''))?.[1] ?? null;
}

function formatNumber(v: number): string {
  return Number.isInteger(v) ? String(v) : String(Math.round(v * 1000) / 1000);
}
