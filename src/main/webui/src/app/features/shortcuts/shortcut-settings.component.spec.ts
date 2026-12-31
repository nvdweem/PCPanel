import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { GlobalShortcut, ShortcutStatus } from '../../models/generated/backend.types';
import { COMMAND_BY_TYPE } from '../commands/command-catalog';
import { ShortcutSettingsComponent } from './shortcut-settings.component';

describe('ShortcutSettingsComponent', () => {
  const shortcut: GlobalShortcut = { id: 'a', keys: 'Ctrl+Alt+K', device: '' };
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ imports: [ShortcutSettingsComponent], providers: [provideHttpClient(), provideHttpClientTesting()] });
    http = TestBed.inject(HttpTestingController);
  });

  async function create(status: ShortcutStatus, desktop?: string) {
    const fixture = TestBed.createComponent(ShortcutSettingsComponent);
    fixture.componentRef.setInput('shortcuts', [shortcut]);
    fixture.detectChanges();
    http.expectOne('/api/shortcuts').flush({ desktop, states: [{ id: 'a', status }] });
    await new Promise(done => setTimeout(done)); // the page keeps refreshing, so it is never stable
    fixture.detectChanges();
    return fixture;
  }

  it('says that another app has the keys', async () => {
    const fixture = await create('TAKEN');
    expect(fixture.nativeElement.textContent).toContain('Another app uses these keys');
    expect(fixture.componentInstance.toAllow()).toBeNull();
    fixture.destroy();
  });

  it('offers to ask the desktop', async () => {
    const fixture = await create('NOT_ALLOWED', 'GNOME');
    fixture.nativeElement.querySelector('.allow button').click();
    http.expectOne({ method: 'POST', url: '/api/shortcuts/allow' }).flush(null);
    fixture.destroy();
  });

  it('adds an action to the chosen moment', async () => {
    const fixture = await create('ACTIVE');
    let saved: GlobalShortcut[] = [];
    fixture.componentInstance.shortcutsChange.subscribe(next => saved = next);
    fixture.componentInstance.addCommand(shortcut, 'released', COMMAND_BY_TYPE.values().next().value!);
    expect(saved[0].released?.commands.length).toBe(1);
    expect(saved[0].pressed).toBeUndefined();
    fixture.destroy();
  });
});
