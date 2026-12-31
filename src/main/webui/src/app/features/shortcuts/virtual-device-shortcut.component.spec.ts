import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { CommandShowVirtualDevice, ShortcutStatus, VirtualDeviceShortcutDto } from '../../models/generated/backend.types';
import { VirtualDeviceShortcutComponent } from './virtual-device-shortcut.component';

describe('VirtualDeviceShortcutComponent', () => {
  const url = '/api/shortcuts/virtual-device/midi%3Avirtual%3A1';
  const show: CommandShowVirtualDevice = { _type: 'device.show-virtual', device: 'midi:virtual:1', place: 'mouse', size: 100, whileHeld: false, seconds: 0 };
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ imports: [VirtualDeviceShortcutComponent], providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    http = TestBed.inject(HttpTestingController);
  });

  async function create(shortcut: VirtualDeviceShortcutDto, status?: ShortcutStatus) {
    const fixture = TestBed.createComponent(VirtualDeviceShortcutComponent);
    fixture.componentRef.setInput('serial', 'midi:virtual:1');
    fixture.detectChanges();
    http.expectOne(url).flush(shortcut);
    http.expectOne('/api/shortcuts').flush({ states: status ? [{ id: shortcut.id, status }] : [] });
    await new Promise(done => setTimeout(done));
    fixture.detectChanges();
    return fixture;
  }

  it('offers keys, which are only taken with a click', async () => {
    const fixture = await create({ suggested: 'Ctrl+Shift+Alt+V', show });
    const button: HTMLButtonElement = fixture.nativeElement.querySelector('button');
    expect(button.textContent).toContain('Add a shortcut');
    button.click();
    fixture.detectChanges();
    http.expectNone({ method: 'PUT' });
    document.querySelector<HTMLButtonElement>('.pc-popup .primary')!.click();
    const saved = http.expectOne({ method: 'PUT', url });
    expect(saved.request.body).toEqual({ keys: 'Ctrl+Shift+Alt+V', show });
    saved.flush({ id: 'a', keys: 'Ctrl+Shift+Alt+V', suggested: 'Ctrl+Shift+Alt+B', show });
    await new Promise(done => setTimeout(done));
    fixture.detectChanges();
    expect(button.textContent).toContain('Ctrl+Shift+Alt+V');
    fixture.destroy();
  });

  it('tells that another app has the keys', async () => {
    const fixture = await create({ id: 'a', keys: 'Ctrl+Alt+K', suggested: 'Ctrl+Shift+Alt+V', show }, 'TAKEN');
    fixture.componentInstance.open.set(true);
    fixture.detectChanges();
    expect(document.querySelector('.pc-popup')!.textContent).toContain('Another app uses these keys');
    fixture.destroy();
  });

  it('takes modifiers by themselves, and tells when those count', async () => {
    const fixture = await create({ id: 'a', keys: 'Ctrl+Alt+Win', suggested: 'Ctrl+Shift+Alt+V', show }, 'ACTIVE');
    fixture.componentInstance.open.set(true);
    fixture.detectChanges();
    const popup = document.querySelector('.pc-popup')!.textContent;
    expect(popup).toContain('No other key');
    expect(popup).toContain('Counts when you let go');
    fixture.destroy();
  });

  it('saves how the device is shown at once, or with the keys when there are none yet', async () => {
    const held = { ...show, whileHeld: true };
    const without = await create({ suggested: 'Ctrl+Shift+Alt+V', show });
    without.componentInstance.setShow(held);
    http.expectNone({ method: 'PUT' });
    expect(without.componentInstance.show().whileHeld).toBeTrue();
    without.componentInstance.set('Ctrl+Alt');
    const made = http.expectOne({ method: 'PUT', url });
    expect(made.request.body).toEqual({ keys: 'Ctrl+Alt', show: held });
    made.flush({ id: 'a', keys: 'Ctrl+Alt', suggested: 'Ctrl+Shift+Alt+V', show: held });
    await new Promise(done => setTimeout(done));

    without.componentInstance.setShow({ ...held, place: 'last' });
    expect(http.expectOne({ method: 'PUT', url }).request.body).toEqual({ keys: 'Ctrl+Alt', show: { ...held, place: 'last' } });
    without.destroy();
  });
});
