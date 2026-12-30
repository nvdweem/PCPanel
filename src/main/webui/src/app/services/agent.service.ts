import { HttpClient, httpResource } from '@angular/common/http';
import { computed, inject, Injectable, signal } from '@angular/core';
import { firstValueFrom, Observable } from 'rxjs';
import { AgentAppDto, AgentRequestDto, AgentStateDto } from '../models/generated/backend.types';
import { ToastService } from '../ui/toast/toast.service';
import { safeResource } from './safe-resource';

/** How something asked of the backend went. */
interface Result { state: string; message: string; }

/** The switch for agents that configure PCPanel over MCP, the ones let in, and the questions they wait on. */
@Injectable({ providedIn: 'root' })
export class AgentService {
  private readonly http = inject(HttpClient);
  private readonly toast = inject(ToastService);

  /** What agents wait for the user to agree to, oldest first; the backend sends the whole list on every change. */
  readonly requests = signal<AgentRequestDto[]>([]);
  readonly state = safeResource(httpResource<AgentStateDto>(() => '/api/agents'));
  /** The known agents PCPanel can put itself in the configuration of. */
  readonly apps = safeResource(httpResource<AgentAppDto[]>(() => '/api/agents/apps'));

  /** The switch as set on the settings page and not saved yet; null while it is as it was. */
  readonly edit = signal<boolean | null>(null);
  readonly enabled = computed(() => this.edit() ?? this.state.value()?.enabled ?? false);
  readonly dirty = computed(() => this.enabled() !== (this.state.value()?.enabled ?? false));

  /** Saves the switch; rejects when that fails, and then keeps the edit. */
  async save(): Promise<void> {
    const enabled = this.enabled();
    this.state.set(await firstValueFrom(this.http.put<AgentStateDto>('/api/agents', { enabled })));
    if (this.edit() === enabled) this.edit.set(null);
  }

  async setPermissions(id: string, permissions: Pick<AgentStateDto['agents'][number], 'runActions' | 'readValues'>): Promise<void> {
    try {
      this.state.set(await firstValueFrom(this.http.put<AgentStateDto>(`/api/agents/connected/${encodeURIComponent(id)}`, permissions)));
    } catch {
      this.toast.show('Could not change this', { kind: 'error' });
      this.state.reload();
    }
  }

  async remove(id: string): Promise<void> {
    try {
      this.state.set(await firstValueFrom(this.http.delete<AgentStateDto>(`/api/agents/connected/${encodeURIComponent(id)}`)));
    } catch {
      this.toast.show('Could not change this', { kind: 'error' });
      this.state.reload();
    }
  }

  connectApp(app: AgentAppDto): Promise<void> {
    return this.changeApp(this.http.post<Result>(`/api/agents/apps/${app.id}`, null), `Added PCPanel to ${app.name}`, app.signIn);
  }

  disconnectApp(app: AgentAppDto): Promise<void> {
    return this.changeApp(this.http.delete<Result>(`/api/agents/apps/${app.id}`), `Removed PCPanel from ${app.name}`);
  }

  private async changeApp(change: Observable<Result>, done: string, next?: string): Promise<void> {
    try {
      const result = await firstValueFrom(change);
      if (result.state === 'failed') this.toast.show('Nothing was changed', { sub: result.message, kind: 'warn', timeout: 8000 });
      else this.toast.show(done, { sub: next, kind: 'success', timeout: next ? 8000 : undefined });
    } catch {
      this.toast.show('Could not change this', { kind: 'error' });
    }
    this.apps.reload();
  }

  async answer(request: AgentRequestDto, allow: boolean, runActions = false, readValues = false, again = false): Promise<void> {
    try {
      const result = await firstValueFrom(this.http.post<Result>(`/api/agents/requests/${request.id}`, { allow, runActions, readValues, again }));
      if (result.state === 'failed') this.toast.show(request.kind === 'run' ? 'This did not run' : 'Nothing was changed', { sub: result.message, kind: 'warn', timeout: 8000 });
    } catch (e: any) {
      if (e?.status !== 404) { // answered in another window already
        this.toast.show('Could not send your answer', { kind: 'error' });
        return;
      }
    }
    this.requests.update(list => list.filter(r => r.id !== request.id));
    this.state.reload();
  }
}
