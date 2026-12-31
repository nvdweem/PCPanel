import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { SettingsDto } from '../models/generated/backend.types';
import { SettingsService } from './settings.service';
import { ThemeService } from './theme.service';

describe('ThemeService', () => {
  const root = document.documentElement;
  const current = signal<Partial<SettingsDto> | undefined>(undefined);

  beforeEach(() => {
    localStorage.removeItem('pcpanel.theme');
    delete root.dataset['theme'];
    current.set(undefined);
    TestBed.configureTestingModule({ providers: [{ provide: SettingsService, useValue: { current } }] });
  });
  afterEach(() => {
    localStorage.removeItem('pcpanel.theme');
    delete root.dataset['theme'];
  });

  it('shows the theme of the settings and keeps it for the next page', () => {
    TestBed.inject(ThemeService);
    current.set({ theme: 'LIGHT' });
    TestBed.tick();
    expect(root.dataset['theme']).toBe('light');
    expect(localStorage.getItem('pcpanel.theme')).toBe('light');
  });

  it('leaves the choice to the system again', () => {
    const service = TestBed.inject(ThemeService);
    service.show('DARK');
    service.show('SYSTEM');
    expect(root.dataset['theme']).toBeUndefined();
    expect(localStorage.getItem('pcpanel.theme')).toBeNull();
  });

  it('keeps what shows while the settings load', () => {
    root.dataset['theme'] = 'dark';
    TestBed.inject(ThemeService);
    TestBed.tick();
    expect(root.dataset['theme']).toBe('dark');
  });

  it('follows a choice made in another tab', () => {
    TestBed.inject(ThemeService);
    window.dispatchEvent(new StorageEvent('storage', { key: 'pcpanel.theme', newValue: 'light' }));
    expect(root.dataset['theme']).toBe('light');
  });
});
