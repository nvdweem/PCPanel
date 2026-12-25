import { HttpClient, httpResource } from '@angular/common/http';
import { inject, Injectable, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { AgentRequestDto, AgentStateDto } from '../models/generated/backend.types';
import { ToastService } from '../ui/toast/toast.service';
import { safeResource } from './safe-resource';

/** The switch, key and list of agents that may configure PCPanel over MCP, and the questions they wait on. */
@Injectable({ providedIn: 'root' })
export class AgentService {
  private readonly http = inject(HttpClient);
  private readonly toast = inject(ToastService);

  /** What agents wait for the user to agree to, oldest first; the backend sends the whole list on every change. */
  readonly requests = signal<AgentRequestDto[]>([]);
  readonly state = safeResource(httpResource<AgentStateDto>(() => '/api/agents'));
  /** The key just made. The backend keeps only a fingerprint of it, so this is the one time it can be shown. */
  readonly newKey = signal<string | null>(null);

  setEnabled(enabled: boolean): Promise<void> {
    return this.update(firstValueFrom(this.http.put<AgentStateDto>('/api/agents', { enabled })));
  }

  makeKey(): Promise<void> {
    return this.update(firstValueFrom(this.http.post<AgentStateDto>('/api/agents/key', null)));
  }

  revokeKey(): Promise<void> {
    return this.update(firstValueFrom(this.http.delete<AgentStateDto>('/api/agents/key')));
  }

  remove(agent: string): Promise<void> {
    return this.update(firstValueFrom(this.http.delete<AgentStateDto>(`/api/agents/connected/${encodeURIComponent(agent)}`)));
  }

  async answer(request: AgentRequestDto, allow: boolean): Promise<void> {
    try {
      const result = await firstValueFrom(this.http.post<{ state: string; message: string }>(`/api/agents/requests/${request.id}`, { allow }));
      if (result.state === 'failed') this.toast.show('Nothing was changed', { sub: result.message, kind: 'warn', timeout: 8000 });
    } catch (e: any) {
      if (e?.status !== 404) { // answered in another window already
        this.toast.show('Could not send your answer', { kind: 'error' });
        return;
      }
    }
    this.requests.update(list => list.filter(r => r.id !== request.id));
    this.state.reload();
  }

  private async update(change: Promise<AgentStateDto>): Promise<void> {
    try {
      const state = await change;
      if (state.key || !state.hasKey) this.newKey.set(state.key ?? null);
      this.state.set({ ...state, key: undefined });
    } catch {
      this.toast.show('Could not change this', { kind: 'error' });
      this.state.reload();
    }
  }
}
