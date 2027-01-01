import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { ProfileDto, SetupExport, SetupExportRequest, SetupPreview, ShareLinkDto, ShareRequest, StarterSetupDto } from '../models/generated/backend.types';

const seg = (v: string) => encodeURIComponent(v);

/** Setups: export a profile, preview and add a shared one as a new profile, starter setups, and sharing links. */
@Injectable({ providedIn: 'root' })
export class SetupService {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/setups';

  export(serial: string, request: SetupExportRequest): Observable<SetupExport> {
    return this.http.post<SetupExport>(`${this.base}/${seg(serial)}/export`, request);
  }

  preview(serial: string, text: string): Observable<SetupPreview> {
    return this.http.post<SetupPreview>(`${this.base}/${seg(serial)}/preview`, text, { headers: { 'Content-Type': 'text/plain' } });
  }

  apply(serial: string, text: string, confirmed: boolean): Observable<ProfileDto> {
    return this.http.post<ProfileDto>(`${this.base}/${seg(serial)}/apply`, text,
      { headers: { 'Content-Type': 'text/plain' }, params: { confirmed } });
  }

  starters(serial: string): Observable<StarterSetupDto[]> {
    return this.http.get<StarterSetupDto[]>(`${this.base}/starters`, { params: { serial } });
  }

  /** The starter setups that ship with the app, for every kind of device. */
  allStarters(): Observable<StarterSetupDto[]> {
    return this.http.get<StarterSetupDto[]>(`${this.base}/starters`);
  }

  starter(id: string): Observable<string> {
    return this.http.get(`${this.base}/starters/${seg(id)}`, { responseType: 'text' });
  }

  shareLink(request: ShareRequest): Observable<ShareLinkDto> {
    return this.http.post<ShareLinkDto>(`${this.base}/share-link`, request);
  }

  browseLink(): Observable<ShareLinkDto> {
    return this.http.get<ShareLinkDto>(`${this.base}/browse-link`);
  }
}

/** The message a refused request carries (the backend explains a refused setup in plain text). */
export function refusal(error: unknown, fallback: string): string {
  const e = error as { error?: unknown };
  return typeof e?.error === 'string' && e.error.trim() ? e.error : fallback;
}
