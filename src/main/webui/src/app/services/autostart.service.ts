import { computed, inject, Injectable } from '@angular/core';
import { HttpClient, HttpErrorResponse, httpResource } from '@angular/common/http';
import { AutostartRequestDto, AutostartStateDto } from '../models/generated/backend.types';
import { ToastService } from '../ui/toast/toast.service';
import { PlatformService } from './platform.service';
import { safeResource } from './safe-resource';

/**
 * The start-at-login registration, read from and written to the backend (the Windows registry or the Linux
 * autostart folder is the single source of truth; nothing is kept in the settings file). Only an installed
 * Windows or Linux build reports it {@link supported}; the UI renders the switch nowhere else. When the Windows installer's "run as
 * administrator" scheduled task exists the switch shows on but is read-only, since that registration is
 * the installer's to change. The exception is {@link elevatedTaskUnsafe}, a task that starts PCPanel from a folder any
 * program can change: the switch then removes it, and {@link set} with true replaces it by a normal start.
 */
@Injectable({ providedIn: 'root' })
export class AutostartService {
  private readonly http = inject(HttpClient);
  private readonly toast = inject(ToastService);
  private readonly platform = inject(PlatformService);
  private readonly state = safeResource(httpResource<AutostartStateDto>(() => '/api/platform/autostart'));

  /** False until the backend answers, so the switch never flashes on a platform that has none. */
  readonly supported = computed(() => this.state.value()?.supported ?? false);
  readonly enabled = computed(() => this.state.value()?.enabled ?? false);
  readonly elevatedTask = computed(() => this.state.value()?.elevatedTask ?? false);
  readonly elevatedTaskUnsafe = computed(() => this.state.value()?.elevatedTaskUnsafe ?? false);

  readonly label = computed(() => this.platform.os() === 'windows' ? 'Start with Windows' : 'Start PCPanel when you sign in');

  set(enabled: boolean): void {
    const body: AutostartRequestDto = { enabled };
    this.http.put<AutostartStateDto>('/api/platform/autostart', body).subscribe({
      next: () => this.state.reload(),
      error: (e: HttpErrorResponse) => {
        this.state.reload();
        this.toast.show(`“${this.label()}” could not be changed`, { sub: e.error?.error ?? e.message, kind: 'error' });
      },
    });
  }
}
