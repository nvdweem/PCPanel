import { computed, effect, inject, Injectable } from '@angular/core';
import { HttpClient, httpResource } from '@angular/common/http';
import { Observable } from 'rxjs';
import { SettingsDto } from '../models/generated/backend.types';
import { safeResource } from './safe-resource';

/** How long a failed settings load waits before it is tried again. */
const RETRY_MS = 2000;

@Injectable({ providedIn: 'root' })
export class SettingsService {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/settings';
  settings = safeResource(httpResource<SettingsDto>(() => '/api/settings'));
  /** The loaded settings, or undefined while they load or after a failed load. */
  readonly current = computed(() => this.settings.hasValue() ? this.settings.value() : undefined);

  constructor() {
    // A load that failed (the backend still starting, a dropped request) is tried again rather than kept as an error.
    effect(onCleanup => {
      if (this.settings.status() !== 'error') return;
      const timer = setTimeout(() => this.settings.reload(), RETRY_MS);
      onCleanup(() => clearTimeout(timer));
    });
  }

  /** The settings as the server has them now. */
  read(): Observable<SettingsDto> {
    return this.http.get<SettingsDto>(this.base);
  }

  updateSettings(settings: SettingsDto): Observable<void> {
    return this.http.put<void>(this.base, settings);
  }
}
