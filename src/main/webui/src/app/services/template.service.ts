import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { TemplateCatalogDto, TemplateMatchDto, TemplatePreviewDto, TemplatePreviewRequestDto } from '../models/generated/backend.types';

/** Where a template belongs, so its variables and preview reflect that control's actions and position. */
export interface TemplateContext {
  serial?: string | null;
  control?: number | null;
  /** overlay | rotate | press | dblpress | hold | release | display (a display's text, rendered for its fader) | condition | notification:<trigger>:<id> */
  slot?: string | null;
  min?: number | null;
  max?: number | null;
  formula?: string | null;
  /** The action's own response curve, when it has one. */
  curve?: string | null;
}

@Injectable({ providedIn: 'root' })
export class TemplateService {
  private readonly http = inject(HttpClient);

  catalog(path: string, ctx: TemplateContext | null): Observable<TemplateCatalogDto> {
    let params = new HttpParams().set('path', path);
    if (ctx?.serial) params = params.set('serial', ctx.serial);
    if (ctx?.control != null) params = params.set('control', ctx.control);
    if (ctx?.slot) params = params.set('slot', ctx.slot);
    return this.http.get<TemplateCatalogDto>('/api/templates/catalog', { params });
  }

  /** Values anywhere whose name or path has every word of `query`, the best first. */
  search(query: string, ctx: TemplateContext | null, limit: number): Observable<TemplateMatchDto[]> {
    let params = new HttpParams().set('q', query).set('limit', limit);
    if (ctx?.serial) params = params.set('serial', ctx.serial);
    if (ctx?.control != null) params = params.set('control', ctx.control);
    if (ctx?.slot) params = params.set('slot', ctx.slot);
    return this.http.get<TemplateMatchDto[]>('/api/templates/search', { params });
  }

  /** What a template gives now, or (`condition`) whether a condition is so. */
  preview(source: string, ctx: TemplateContext | null, condition = false): Observable<TemplatePreviewDto> {
    const body: TemplatePreviewRequestDto = {
      source,
      condition: condition || undefined,
      serial: ctx?.serial ?? undefined,
      control: ctx?.control ?? 0,
      slot: ctx?.slot ?? undefined,
      min: ctx?.min ?? undefined,
      max: ctx?.max ?? undefined,
      formula: ctx?.formula || undefined,
      curve: ctx?.curve || undefined,
    };
    return this.http.post<TemplatePreviewDto>('/api/templates/preview', body);
  }
}
