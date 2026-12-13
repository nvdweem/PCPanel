import { computed, effect, inject, Injectable } from '@angular/core';
import { HttpClient, httpResource } from '@angular/common/http';
import { Observable } from 'rxjs';
import { SettingsDto } from '../models/generated/backend.types';

/** How long a failed settings load waits before it is tried again. */
const RETRY_MS = 2000;

@Injectable({ providedIn: 'root' })
export class SettingsService {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/settings';
  settings = httpResource<SettingsDto>(() => '/api/settings');
  /** The loaded settings, or undefined while they load or after a failed load. Unlike `settings.value()`, which
   *  throws while the resource is in error, this is safe to read from any template or computed. */
  readonly current = computed(() => this.settings.hasValue() ? this.settings.value() : undefined);

  constructor() {
    // A load that failed (the backend still starting, a dropped request) is tried again rather than kept as an error.
    effect(onCleanup => {
      if (this.settings.status() !== 'error') return;
      const timer = setTimeout(() => this.settings.reload(), RETRY_MS);
      onCleanup(() => clearTimeout(timer));
    });
  }

  updateSettings(settings: SettingsDto): Observable<void> {
    return this.http.put<void>(this.base, settings);
  }
}
