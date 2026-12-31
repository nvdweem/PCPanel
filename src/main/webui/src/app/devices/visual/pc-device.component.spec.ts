import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { DebugService } from '../../services/debug.service';
import { pcPanelDescriptor } from '../../services/device-capabilities.service';
import { DeviceStateService } from '../../services/device-state.service';
import { panelDesign } from '../designs/panel-design';
import { AssignmentChipsService } from './assignment-chips.service';
import { PcDeviceComponent } from './pc-device.component';

/** The overlay draws from the same design, so a control that is elsewhere here would make the two differ. */
describe('PcDeviceComponent', () => {
  for (const kind of ['PCPANEL_PRO', 'PCPANEL_MINI', 'PCPANEL_RGB']) {
    it(`has the controls of a ${kind} where its design has them`, () => {
      TestBed.configureTestingModule({
        providers: [
          { provide: DeviceStateService, useValue: { snapshotFor: () => signal({ deviceType: kind, descriptor: pcPanelDescriptor(kind), analogValues: [] }) } },
          { provide: DebugService, useValue: { deviceTypeOverride: () => null } },
          { provide: AssignmentChipsService, useValue: { controlChips: () => [], slotChip: () => null, overlayIconSrc: () => undefined } },
        ],
      });
      const fixture = TestBed.createComponent(PcDeviceComponent);
      fixture.componentRef.setInput('serial', 'x');
      document.body.append(fixture.nativeElement);
      fixture.detectChanges();

      const design = panelDesign(kind);
      const chassis = fixture.nativeElement.querySelector('.chassis') as HTMLElement;
      const from = chassis.getBoundingClientRect();
      const left = from.x + chassis.clientLeft;
      const top = from.y + chassis.clientTop;
      const boxes = (selector: string) => [...fixture.nativeElement.querySelectorAll(selector)].map((e: HTMLElement) => {
        const r = e.getBoundingClientRect();
        return [r.x - left, r.y - top, r.width, r.height].map(Math.round);
      });
      const rects = (part: string) => design.controls.filter(c => c.kind === part).map(({ rect: r }) => [r.x, r.y, r.w, r.h].map(Math.round));

      expect([chassis.clientWidth, chassis.clientHeight]).toEqual([design.layout.width, design.layout.height]);
      expect(boxes('.knob')).toEqual(rects('litKnob'));
      expect(boxes('.fader')).toEqual(rects('litSlider'));
      expect(boxes('.logo')).toEqual(rects('litLogo'));
      expect(boxes('.k-label, .s-label').map(b => b[1])).toEqual(design.controls.filter(c => c.labelRect).map(c => c.labelRect!.y));
      fixture.nativeElement.remove();
    });
  }
});
