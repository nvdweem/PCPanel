import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, map } from 'rxjs';
import { LearnedSourceDto, MidiTemplateInfoDto, ShareLinkDto } from '../models/generated/backend.types';
import { TemplateJson } from '../features/template-builder/template-model';

const seg = (v: string) => encodeURIComponent(v);
const text = { headers: { 'Content-Type': 'text/plain' } };

/** MIDI device templates: read, save, delete, import and share them, learn a device, and try an output on it. */
@Injectable({ providedIn: 'root' })
export class MidiTemplateService {
  private readonly http = inject(HttpClient);

  get(id: string): Observable<TemplateJson> {
    return this.http.get(`/api/midi/templates/${seg(id)}`, { responseType: 'text' }).pipe(map(t => JSON.parse(t) as TemplateJson));
  }

  /** {@code renames} are [saved id, new id] pairs of controls renamed since the last save. */
  save(template: TemplateJson, renames: [string, string][] = []): Observable<MidiTemplateInfoDto> {
    const params = renames.length ? { params: { rename: renames.map(([from, to]) => `${from}:${to}`) } } : {};
    return this.http.put<MidiTemplateInfoDto>('/api/midi/templates', JSON.stringify(template), { ...text, ...params });
  }

  delete(id: string): Observable<void> {
    return this.http.delete<void>(`/api/midi/templates/${seg(id)}`);
  }

  /** Adds a shared template; one with the id of yours replaces it with `replace`, else it is kept next to it under a new id. */
  import(json: string, replace = false): Observable<MidiTemplateInfoDto> {
    return this.http.post<MidiTemplateInfoDto>('/api/midi/templates/import', json, { ...text, params: { replace } });
  }

  shareLink(id: string): Observable<ShareLinkDto> {
    return this.http.post<ShareLinkDto>(`/api/midi/templates/${seg(id)}/share-link`, null);
  }

  startLearning(device: string): Observable<void> {
    return this.http.post<void>(`/api/midi/devices/${seg(device)}/learn`, null);
  }

  learned(device: string): Observable<LearnedSourceDto[]> {
    return this.http.get<LearnedSourceDto[]>(`/api/midi/devices/${seg(device)}/learn`);
  }

  stopLearning(device: string): Observable<void> {
    return this.http.delete<void>(`/api/midi/devices/${seg(device)}/learn`);
  }

  testOutput(device: string, template: TemplateJson, control: string): Observable<void> {
    return this.http.post<void>(`/api/midi/devices/${seg(device)}/test-output`, JSON.stringify(template), { ...text, params: { control } });
  }
}
