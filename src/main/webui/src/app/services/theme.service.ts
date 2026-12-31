import { DOCUMENT, effect, inject, Injectable } from '@angular/core';
import { UiTheme } from '../models/generated/backend.types';
import { SettingsService } from './settings.service';

/** Where the browser keeps the chosen theme; `index.html` reads it before anything is drawn. */
const STORAGE_KEY = 'pcpanel.theme';

/**
 * Puts the chosen theme on the page: `data-theme` on the root picks the color scheme (`styles.scss`), without it the page
 * follows the system by itself. The setting is the server's; the browser keeps a copy, for a page that can't read it
 * yet (loading, or locked) and for the other open tabs.
 */
@Injectable({ providedIn: 'root' })
export class ThemeService {
  private readonly document = inject(DOCUMENT);
  private readonly settings = inject(SettingsService);

  constructor() {
    effect(() => {
      const theme = this.settings.current()?.theme;
      if (theme) this.show(theme);
    });
    this.document.defaultView?.addEventListener('storage', e => {
      if (e.key === STORAGE_KEY) this.apply(e.newValue);
    });
  }

  /** Shows `theme` right away, here and in the other tabs. Saving it is up to the caller. */
  show(theme: UiTheme): void {
    this.apply(theme.toLowerCase());
    try {
      if (theme === 'SYSTEM') localStorage.removeItem(STORAGE_KEY);
      else localStorage.setItem(STORAGE_KEY, theme.toLowerCase());
    } catch { /* no storage: the theme shows once the settings are read */ }
  }

  private apply(theme: string | null): void {
    const root = this.document.documentElement;
    if (theme === 'light' || theme === 'dark') root.dataset['theme'] = theme;
    else delete root.dataset['theme'];
  }
}
