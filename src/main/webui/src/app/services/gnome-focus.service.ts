import { computed, inject, Injectable } from '@angular/core';
import { HttpClient, HttpErrorResponse, httpResource } from '@angular/common/http';
import { GnomeFocusDto, GnomeFocusRequestDto } from '../models/generated/backend.types';
import { ToastService } from '../ui/toast/toast.service';
import { safeResource } from './safe-resource';

/** PCPanel's GNOME Shell extension, which tells it which app is in front; {@link supported} only in a GNOME session. */
@Injectable({ providedIn: 'root' })
export class GnomeFocusService {
  private readonly http = inject(HttpClient);
  private readonly toast = inject(ToastService);
  private readonly state = safeResource(httpResource<GnomeFocusDto>(() => '/api/platform/gnome-focus'));

  readonly supported = computed(() => this.state.value()?.supported ?? false);
  readonly installed = computed(() => this.state.value()?.installed ?? false);
  readonly unavailable = computed(() => this.state.value()?.unavailable);
  /** GNOME loads a new extension at login. */
  readonly waitsForLogin = computed(() => this.installed() && !this.state.value()?.running);

  set(installed: boolean): void {
    const body: GnomeFocusRequestDto = { installed };
    this.http.put<GnomeFocusDto>('/api/platform/gnome-focus', body).subscribe({
      next: () => this.state.reload(),
      error: (e: HttpErrorResponse) => {
        this.state.reload();
        this.toast.show('The GNOME extension could not be changed', { sub: e.error?.error ?? e.message, kind: 'error' });
      },
    });
  }
}
