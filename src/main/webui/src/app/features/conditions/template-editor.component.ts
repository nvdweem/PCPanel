import {
  ChangeDetectionStrategy, Component, computed, DestroyRef, effect, ElementRef, HostListener, inject, input, OnDestroy, output, signal, untracked, viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { CdkConnectedOverlay, ConnectedPosition, OverlayModule } from '@angular/cdk/overlay';
import { catchError, debounceTime, forkJoin, interval, map, of, Subject, switchMap } from 'rxjs';
import { TemplateMatchDto, TemplatePreviewDto, TemplateProblemDto, TemplateVariableDto } from '../../models/generated/backend.types';
import { HistoryService } from '../../services/history.service';
import { PlatformService } from '../../services/platform.service';
import { DIGIT_HEIGHT, DIGIT_WIDTH, digitPaths } from '../../devices/visual/segment-digits';
import { TemplateContext, TemplateService } from '../../services/template.service';
import { AutofocusDirective, IconComponent, StatusDotComponent } from '../../ui';
import { ROW_GROUPS } from '../commands/command-rows';
import { GroupStatusService } from '../commands/group-status.service';
import { ListRow, RowListComponent } from '../commands/row-list.component';
import { ArgFieldComponent } from './arg-field.component';
import { Edit, EditorMode, EditSteps, highlight, insertCondition, insertFunction, insertValue, insertWord, leaveOutSigns, Span, tagAt, Typing, typingAt } from './editor-text';
import { editorGroups, EditorValue, findValues, functionValue, iconOf, integrationOf, wordsFor } from './editor-values';
import { Args, ArgSpec, complete, conditionOf, fill, finished, startOf, WHEN_ROWS, WhenChoice, WhenRow } from './value-rows';
import { WhenFieldsComponent } from './when-fields.component';

/** A row of the list that opens while typing. */
interface Match { value: EditorValue; live?: string; }
/** What still needs choosing before it is written: a value of an app, or a whole condition. */
type Asking = { kind: 'value'; value: EditorValue; args: Args } | { kind: 'condition'; choice: WhenChoice };

/** What is typed is handed on after this pause, or on leaving the field. */
const PAUSE_MS = 400;
const FOUND = 30;
const NEW_LINE = '\n~~\n';

/** A value as a person would say it. */
function inWords(value: string): string { return value === 'true' ? 'yes' : value === 'false' ? 'no' : value; }

/**
 * The field for a text with values in it, `{{ name }}`, for a condition, `obs.streaming && muted`, and for a level (a number
 * from 0 to 100). Values are marked; typing one opens a list at the word that searches everything, "Insert value" opens the
 * same values by group with a search field of its own, and what comes out stands below. A mistake is underlined and comes with a fix.
 *
 * Ctrl+Z takes back a word or an inserted value; what was typed is one step for the undo of the app.
 */
@Component({
  selector: 'pc-template-input',
  standalone: true,
  imports: [OverlayModule, AutofocusDirective, IconComponent, StatusDotComponent, RowListComponent, ArgFieldComponent, WhenFieldsComponent],
  templateUrl: './template-editor.component.html',
  styleUrl: './template-editor.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TemplateInputComponent implements OnDestroy {
  private static count = 0;
  private readonly templates = inject(TemplateService);
  private readonly history = inject(HistoryService);
  private readonly status = inject(GroupStatusService);
  private readonly platform = inject(PlatformService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly value = input<string>('');
  readonly valueChange = output<string>();
  readonly mode = input<EditorMode>('text');
  readonly placeholder = input<string>('');
  readonly context = input<TemplateContext | null>(null);
  /** The lines of the display it is for, each named; 0 for a text of any length. */
  readonly lines = input(0);
  /** Only the field, for a place beside another one. */
  readonly compact = input(false);
  readonly showPreview = input(true);
  /** It drives an output: what it gives now is followed. */
  readonly live = input(false);

  readonly listId = `pc-editor-list-${TemplateInputComponent.count++}`;
  readonly draft = signal('');
  readonly focused = signal(false);
  private readonly area = viewChild.required<ElementRef<HTMLTextAreaElement>>('area');
  private readonly back = viewChild.required<ElementRef<HTMLElement>>('back');
  private steps = new EditSteps({ text: '', caret: 0 });
  /** What the page was last given, or gave. */
  private given = '';
  private edited = false;
  private timer?: ReturnType<typeof setTimeout>;

  readonly preview = signal<TemplatePreviewDto | null>(null);
  /** The text {@link preview} is about; its places mean nothing in another one. */
  private readonly previewed = signal('');
  private readonly previewRequests = new Subject<string>();

  constructor() {
    const destroy = inject(DestroyRef);
    effect(() => {
      const value = this.value() ?? '';
      untracked(() => {
        // the page's answer to what was typed here says nothing new
        if (value.trimEnd() === this.given.trimEnd() && this.focused() || value === this.draft()) this.given = value;
        else this.reset(value);
      });
    });
    effect(() => {
      const text = this.draft();
      this.context();
      this.mode();
      untracked(() => {
        this.previewRequests.next(text);
        requestAnimationFrame(() => this.grow());
      });
    });
    this.previewRequests.pipe(
      debounceTime(250),
      switchMap(text => this.wantsPreview(text) ? this.templates.preview(this.asTemplate(text), this.context(), this.mode() === 'condition')
        .pipe(map(p => ({ text, p })), catchError(() => of({ text, p: null }))) : of({ text, p: null })),
      takeUntilDestroyed(),
    ).subscribe(({ text, p }) => {
      this.previewed.set(text);
      this.preview.set(p);
    });
    interval(1000).pipe(takeUntilDestroyed()).subscribe(() => { if (this.live() && !document.hidden) this.previewRequests.next(this.draft()); });
    this.searches.pipe(debounceTime(80), switchMap(t => this.find(t)), takeUntilDestroyed()).subscribe(found => this.showFound(found));
    this.valueSearches.pipe(debounceTime(80), switchMap(query => this.searchValues(query).pipe(map(found => ({ query, found })))), takeUntilDestroyed())
      .subscribe(({ query, found }) => this.showSearched(query, found));
    destroy.onDestroy(this.history.registerDraft(() => this.handOver()));
  }

  ngOnDestroy(): void { this.handOver(); }

  private reset(value: string): void {
    this.given = value;
    clearTimeout(this.timer);
    this.timer = undefined;
    this.draft.set(value);
    this.steps = new EditSteps({ text: value, caret: value.length });
    this.closeLists();
  }

  // ── how it looks ──────────────────────────────────────────────────────────
  readonly problems = computed<TemplateProblemDto[]>(() => this.draft() === this.previewed() ? (this.preview()?.problems ?? []).map(p => this.placed(p)).filter(p => !this.beingTyped(p)) : []);
  /** What the list is open for isn't finished, so it isn't wrong yet. */
  private beingTyped(p: TemplateProblemDto): boolean {
    const word = this.matches().length ? this.typing?.word : undefined;
    return !!word && p.start < word.end && p.end > word.start;
  }
  readonly mistakes = computed(() => this.problems().filter(p => p.kind !== 'word'));
  readonly shownLines = computed(() => {
    const lines = highlight(this.draft(), this.mode(), this.mistakes());
    // a display's lines are all there, also the empty ones below the text
    while (lines.length < this.lines()) lines.push({ segments: [] });
    return lines;
  });
  readonly gutter = computed<'names' | 'numbers' | null>(() => this.lines() > 1 ? 'names' : !this.lines() && this.mode() === 'text' && this.shownLines().length > 1 ? 'numbers' : null);
  /** What a text shows on a display. */
  readonly onDisplay = computed(() => this.mode() === 'text' && (this.lines() > 0 || !!this.context()?.slot?.match(/^(display|notification:)/)));
  readonly outcome = computed(() => {
    const p = this.preview();
    if (!p || !this.showPreview() || p.error || this.mistakes().length) return null;
    return p.output;
  });
  /** A display of digits' text, as it stands there. */
  readonly digits = computed(() => {
    const digits = this.preview()?.digits;
    return digits?.length ? { box: `0 0 ${digits.length * DIGIT_WIDTH} ${DIGIT_HEIGHT}`, width: digits.length * 16, ...digitPaths(digits) } : null;
  });
  readonly verdict = computed(() => this.mode() === 'condition' && this.preview() && !this.mistakes().length && this.draft().trim() ? this.preview()!.verdict !== 'off' : null);
  readonly error = computed<{ message: string; problem?: TemplateProblemDto } | null>(() => {
    const p = this.preview();
    if (!p || !this.showPreview()) return null;
    const first = this.mistakes()[0];
    if (first) return { message: first.message, problem: first };
    if (p.error) return { message: p.error };
    return this.mode() === 'text' && p.literalTags.length ? { message: `Not a value, shown as text: ${p.literalTags.join(', ')}` } : null;
  });
  /** A value typed as a word. */
  readonly hint = computed(() => this.error() ? null : this.problems().find(p => p.kind === 'word') ?? null);

  private wantsPreview(text: string): boolean {
    return this.showPreview() && (this.mode() === 'text' ? text.includes('{{') || this.onDisplay() && !!text.trim() : !!text.trim());
  }
  /** A level is asked for as the template it stands for, a condition as it is. */
  private asTemplate(text: string): string { return this.bareLevel(text) ? `{{ ${text} }}` : text; }
  private bareLevel(text: string): boolean { return this.mode() === 'level' && !text.includes('{{') && !/^[-0-9.,%\s]+$/.test(text); }
  private placed(p: TemplateProblemDto): TemplateProblemDto {
    const by = this.bareLevel(this.draft()) ? 3 : 0;
    return by ? { ...p, start: p.start - by, end: p.end - by } : p;
  }

  private grow(): void {
    const el = this.area().nativeElement;
    el.style.height = `${this.back().nativeElement.offsetHeight}px`;
  }

  // ── editing ───────────────────────────────────────────────────────────────
  private get caret(): number { return this.area().nativeElement.selectionStart ?? this.draft().length; }
  private get selection(): Span { const el = this.area().nativeElement; return { start: el.selectionStart, end: el.selectionEnd }; }

  onInput(event: Event): void {
    const el = this.area().nativeElement;
    const e = event as InputEvent;
    let next: Edit = { text: el.value, caret: el.selectionStart };
    if (this.mode() !== 'text' && /\{\{|}}/.test(next.text)) next = leaveOutSigns(next.text, next.caret);
    else if (this.mode() === 'text') next = this.closeSigns(next, e.data);
    const limit = this.lines();
    if (limit && e.inputType === 'insertLineBreak' && next.text.split('\n').length > Math.max(limit, this.draft().split('\n').length)) next = { text: this.draft(), caret: next.caret - 1 };
    this.apply(next, e.inputType === 'insertText' || e.inputType === 'insertLineBreak');
    this.typed();
  }

  /** Typing {{ writes its closing signs too, and typing those goes past them. */
  private closeSigns(next: Edit, typed: string | null): Edit {
    const { text, caret } = next;
    if (typed === '{' && text.slice(0, caret).endsWith('{{') && !text.slice(0, caret).endsWith('{{{') && !tagAt(text, caret)?.closed) {
      return { text: `${text.slice(0, caret)}  }}${text.slice(caret)}`, caret: caret + 1 };
    }
    if (typed === '}') {
      const ahead = /^(\s*)(}+)/.exec(text.slice(caret));
      const behind = /}*$/.exec(text.slice(0, caret))![0].length;
      if (ahead && behind + ahead[2].length > 2) return { text: text.slice(0, caret - 1) + text.slice(caret), caret: caret - 1 + ahead[1].length + 1 };
    }
    return next;
  }

  /** Shows an edit and hands it on after a pause. */
  private apply(next: Edit, typed: boolean): void {
    if (!this.edited) {
      this.edited = true;
      // what was changed before belongs to an earlier step
      void this.history.endEdit();
    }
    this.steps.add(next, typed);
    this.show(next);
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.handOver(), PAUSE_MS);
  }

  private show(next: Edit): void {
    const el = this.area().nativeElement;
    if (el.value !== next.text) el.value = next.text;
    if (el.selectionStart !== next.caret || el.selectionEnd !== next.caret) el.setSelectionRange(next.caret, next.caret);
    this.draft.set(next.text);
  }

  private handOver(): void {
    clearTimeout(this.timer);
    this.timer = undefined;
    const text = this.draft();
    if (text === this.given) return;
    this.given = text;
    this.valueChange.emit(text);
  }

  private step(edit: Edit | null): void {
    if (!edit) return;
    this.closeLists();
    this.show(edit);
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.handOver(), PAUSE_MS);
  }

  fix(problem: TemplateProblemDto): void {
    const text = this.draft();
    this.apply({ text: text.slice(0, problem.start) + (problem.fix ?? '') + text.slice(problem.end), caret: problem.start + (problem.fix ?? '').length }, false);
    this.area().nativeElement.focus();
  }

  @HostListener('focusin') onFocus(): void { this.focused.set(true); }
  @HostListener('focusout') onFocusOut(): void { setTimeout(() => this.leaveIfLeft()); }

  /** Leaving the field ends the edit: it is one step to undo. The lists that belong to the field don't count as leaving. */
  leaveIfLeft(): void {
    if (this.asking() || this.picking() || (this.host.nativeElement.contains(document.activeElement) || this.browseBox()?.nativeElement.contains(document.activeElement)) && document.hasFocus()) return;
    this.closeLists();
    this.focused.set(false);
    this.handOver();
    if (!this.edited) return;
    this.edited = false;
    void this.history.endEdit();
  }

  onKey(event: KeyboardEvent): void {
    const command = event.ctrlKey || event.metaKey;
    const key = event.key.toLowerCase();
    if (command && !event.altKey && (key === 'z' || key === 'y')) {
      event.preventDefault();
      event.stopPropagation();
      this.step(key === 'y' || event.shiftKey ? this.steps.redo() : this.steps.undo());
      return;
    }
    if (command && event.key === ' ') {
      event.preventDefault();
      this.toggleBrowse();
      return;
    }
    if (this.browsing()) this.browseKey(event);
    else if (this.matches().length) this.matchKey(event);
  }

  onCaret(): void {
    if (this.caret === this.lastCaret) return;
    this.steps.moved(this.caret);
    this.lastCaret = this.caret;
    if (this.matches().length && !this.matchKeyDown) this.typed();
  }
  private lastCaret = -1;
  private matchKeyDown = false;

  // ── the list while typing ─────────────────────────────────────────────────
  private readonly searches = new Subject<Typing | null>();
  private typing: Typing | null = null;
  readonly matches = signal<Match[]>([]);
  readonly active = signal(0);
  /** Where the word starts, for the list to open at. */
  readonly anchor = signal({ left: 0, top: 0, height: 0 });
  private readonly matchOverlay = viewChild<CdkConnectedOverlay>('matchOverlay');
  /** The wide list keeps its groups at the caret: it moves only as far left as it must. */
  readonly browsePositions: ConnectedPosition[] = [
    { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 6 },
    { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom', offsetY: -6 },
  ];
  readonly positions: ConnectedPosition[] = [
    { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 6 },
    { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom', offsetY: -6 },
    { originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top', offsetY: 6 },
    { originX: 'end', originY: 'top', overlayX: 'end', overlayY: 'bottom', offsetY: -6 },
  ];

  private typed(): void {
    this.browsing.set(false);
    this.lastCaret = this.caret;
    this.typing = this.selection.start === this.selection.end ? typingAt(this.draft(), this.caret, this.mode()) : null;
    if (!this.typing) this.matches.set([]);
    this.searches.next(this.typing);
  }

  private find(typing: Typing | null) {
    if (!typing) return of(null);
    const context = this.context();
    const dot = typing.query.lastIndexOf('.');
    const path = dot > 0 && !/\([^)]*$/.test(typing.query) ? typing.query.slice(0, dot) : '';
    return forkJoin({
      typing: of(typing),
      phrase: typing.phrase ? this.searchValues(typing.phrase.query) : of<TemplateMatchDto[]>([]),
      word: this.searchValues(typing.query),
      under: path ? this.templates.catalog(path, context).pipe(map(c => c.items), catchError(() => of<TemplateVariableDto[]>([]))) : of<TemplateVariableDto[]>([]),
    });
  }

  /** Values anywhere, those of the integrations that are switched on. */
  private searchValues(query: string) {
    return this.templates.search(query.replace(/\W+/g, ' '), this.context(), FOUND)
      .pipe(map(found => found.filter(m => this.status.lists(integrationOf(m.group)))), catchError(() => of<TemplateMatchDto[]>([])));
  }

  private showFound(found: { typing: Typing; phrase: TemplateMatchDto[]; word: TemplateMatchDto[]; under: TemplateVariableDto[] } | null): void {
    if (!found || found.typing !== this.typing) return;
    const { typing } = found;
    const phrase = found.phrase.length > 0;
    if (phrase) this.typing = { word: typing.phrase!, query: typing.phrase!.query };
    const all: Match[] = phrase ? [] : wordsFor(typing.query).map(value => ({ value }));
    const dot = typing.query.lastIndexOf('.');
    const partial = typing.query.slice(dot + 1).toLowerCase();
    for (const item of found.under) {
      if (!item.name.toLowerCase().includes(partial) && !(item.label ?? '').toLowerCase().includes(partial)) continue;
      if (item.kind === 'function') all.push({ value: functionValue(item) });
      else if (item.value != null) all.push(this.match(`${typing.query.slice(0, dot)}.${item.insert}`, '', item.label || item.name, '', item.value));
    }
    for (const m of phrase ? found.phrase : found.word) if (m.kind === 'value' && !all.some(a => a.value.insert === m.insert)) all.push(this.match(m.insert, m.group, m.title, m.property, m.value));
    // what stands there in full has nothing left to choose
    const left = all.filter(a => a.value.insert !== typing.query).slice(0, FOUND);
    this.matches.set(left);
    this.active.set(0);
    if (left.length) this.place(this.typing!.word.start);
  }

  private match(insert: string, group: string, title: string, property: string, live?: string): Match {
    return { value: { key: insert, group, title, property, icon: iconOf(insert, group || insert.split('.')[0]), code: insert, insert, kind: 'value' }, live: live == null ? live : inWords(live) };
  }

  inWords(value: string | undefined): string { return value == null ? '—' : inWords(value); }

  /** What will be written, as it stands there. */
  code(value: EditorValue): string { return this.mode() === 'text' && value.kind === 'value' ? `{{ ${value.code} }}` : value.code; }

  private matchKey(event: KeyboardEvent): void {
    const count = this.matches().length;
    this.matchKeyDown = true;
    setTimeout(() => this.matchKeyDown = false);
    switch (event.key) {
      case 'ArrowDown': this.active.set((this.active() + 1) % count); break;
      case 'ArrowUp': this.active.set((this.active() - 1 + count) % count); break;
      case 'Enter': case 'Tab': this.take(this.matches()[this.active()].value); break;
      case 'Escape': this.closeLists(); break;
      default: return;
    }
    event.preventDefault();
    event.stopPropagation();
    this.reveal(`${this.listId}-${this.active()}`);
  }

  take(value: EditorValue): void {
    this.write(value, this.typing?.word ?? this.selection, value.insert);
  }

  /** Writes a value in the text, and goes on behind it. */
  private write(value: EditorValue, place: Span, insert: string): void {
    const text = this.draft();
    const mode = this.mode();
    let next: Edit;
    if (value.kind === 'word') next = insertWord(text, place, insert, mode);
    else if (value.kind === 'function') {
      const dot = this.typing && place === this.typing.word ? this.typing.query.lastIndexOf('.') : -1;
      next = insertFunction(text, dot >= 0 ? { start: place.start + dot, end: place.end } : place, insert, mode);
    } else if (value.kind === 'snippet') {
      const at = insert.indexOf('\u0000');
      const from = tagAt(text, place.start) ? text.indexOf('}}', place.start) + 2 || text.length : place.start;
      next = { text: text.slice(0, from) + insert.replace('\u0000', '') + text.slice(Math.max(from, place.end)), caret: from + at };
    } else next = insertValue(text, place, insert, mode);
    this.apply(next, false);
    this.closeLists();
    this.lastCaret = next.caret;
    this.area().nativeElement.focus();
  }

  // ── Insert value ──────────────────────────────────────────────────────────
  readonly browsing = signal(false);
  private place_: Span = { start: 0, end: 0 };
  private readonly functions = signal<TemplateVariableDto[]>([]);
  readonly groups = computed(() => editorGroups(this.mode() === 'text', !!this.context()?.slot?.startsWith('notification:'), this.functions(), g => this.status.lists(g), this.platform.os() === 'mac'));
  readonly group = signal(0);
  /** The value the arrows or the pointer are on; -1 while they are on the groups. */
  readonly item = signal(-1);
  readonly query = signal('');
  readonly searching = computed(() => !!this.query().trim());
  /** What the app found for the query, beyond the values of the groups; null until it answered. */
  private readonly elsewhere = signal<EditorValue[] | null>(null);
  readonly searched = computed(() => this.searching() && this.elsewhere() !== null);
  private readonly valueSearches = new Subject<string>();
  private readonly browseBox = viewChild<ElementRef<HTMLElement>>('browseBox');
  readonly values = computed(() => {
    if (!this.searching()) return this.groups()[this.group()]?.values ?? [];
    const own = findValues(this.groups(), this.query());
    return [...own, ...(this.elsewhere() ?? []).filter(v => !own.some(o => o.insert === v.insert))];
  });
  /** What the values without anything to choose are now, by what is written. */
  private readonly now = signal(new Map<string, string>());

  nowOf(value: EditorValue): string { return this.now().get(value.insert) ?? ''; }

  browse(): void {
    const area = this.area().nativeElement;
    this.place_ = this.selection;
    area.focus();
    this.typing = null;
    this.matches.set([]);
    this.group.set(0);
    this.query.set('');
    this.item.set(-1);
    this.place(this.place_.start);
    this.browsing.set(true);
    if (!this.functions().length) {
      forkJoin([this.templates.catalog('percent', null), this.templates.catalog('name', null), this.templates.catalog('', null)].map(o => o.pipe(map(c => c.items), catchError(() => of<TemplateVariableDto[]>([])))))
        .subscribe(lists => {
          const functions = lists.flat().filter(i => i.kind === 'function');
          this.functions.set(functions.filter((f, i) => functions.findIndex(o => o.name === f.name) === i));
        });
    }
    this.readNow();
  }

  /** Reads what the values of the open group are now. */
  private readNow(): void {
    const plain = this.values().filter(v => v.kind === 'value' && !v.row?.args.length && /^[\w.]+$/.test(v.insert) && !this.now().has(v.insert));
    if (!plain.length) return;
    this.templates.preview(plain.map(v => `{{ ${v.insert} }}`).join(NEW_LINE), this.context()).subscribe({
      next: p => {
        const outputs = (p.output ?? '').split(NEW_LINE);
        if (outputs.length !== plain.length) return;
        this.now.update(now => new Map([...now, ...plain.map((v, i) => [v.insert, outputs[i].includes('{{') ? '' : inWords(outputs[i])] as [string, string])]));
      }, error: () => {},
    });
  }

  /** The first match is ready for Enter. */
  search(query: string): void {
    this.query.set(query);
    this.elsewhere.set(null);
    this.item.set(this.searching() ? 0 : -1);
    if (this.searching()) this.valueSearches.next(query);
    this.reveal(`${this.listId}-v0`);
  }

  private showSearched(query: string, found: TemplateMatchDto[]): void {
    if (!this.browsing() || query !== this.query()) return;
    const values = found.filter(m => m.kind === 'value').map(m => this.match(m.insert, m.group, m.title, m.property, m.value));
    this.now.update(now => new Map([...now, ...values.filter(m => m.live != null).map(m => [m.value.insert, m.live!] as [string, string])]));
    this.elsewhere.set(values.map(m => m.value));
    this.readNow();
  }

  onSearchKey(event: KeyboardEvent): void {
    if ((event.ctrlKey || event.metaKey) && event.key === ' ') {
      event.preventDefault();
      this.leaveBrowse();
    } else this.browseKey(event);
  }

  /** A click in the list leaves the focus where it is, except one in its search field. */
  keepFocus(event: MouseEvent): void { if (!(event.target instanceof HTMLInputElement)) event.preventDefault(); }

  /** Closes the list and goes on in the text where it was. */
  private leaveBrowse(): void {
    this.closeLists();
    const area = this.area().nativeElement;
    area.focus();
    area.setSelectionRange(this.place_.start, this.place_.end);
  }

  toggleBrowse(): void { this.browsing() ? this.leaveBrowse() : this.browse(); }

  showGroup(index: number): void {
    if (this.group() !== index) {
      this.group.set(index);
      this.readNow();
    }
    this.item.set(-1);
  }

  private browseKey(event: KeyboardEvent): void {
    const inValues = this.item() >= 0;
    if (this.searching() && (!this.values().length && event.key !== 'Escape' || event.key === 'ArrowLeft' || event.key === 'ArrowRight')) return;
    switch (event.key) {
      case 'ArrowDown': case 'ArrowUp': {
        const by = event.key === 'ArrowDown' ? 1 : -1;
        if (inValues) this.item.set((this.item() + by + this.values().length) % this.values().length);
        else this.showGroup((this.group() + by + this.groups().length) % this.groups().length);
        break;
      }
      case 'ArrowRight': if (inValues) return; this.item.set(0); break;
      case 'ArrowLeft': if (!inValues) return; this.item.set(-1); break;
      case 'Enter': case 'Tab': inValues ? this.pickValue(this.values()[this.item()]) : this.item.set(0); break;
      case 'Escape': this.leaveBrowse(); break;
      default: return;
    }
    event.preventDefault();
    event.stopPropagation();
    this.reveal(this.item() >= 0 ? `${this.listId}-v${this.item()}` : `${this.listId}-g${this.group()}`);
  }

  pickValue(value: EditorValue): void {
    if (value.row?.args.length) {
      this.browsing.set(false);
      this.asking.set({ kind: 'value', value, args: {} });
    } else this.write(value, this.place_, value.insert);
  }

  // ── Insert condition ──────────────────────────────────────────────────────
  readonly picking = signal(false);
  readonly conditionRows = computed<ListRow[]>(() => {
    const mac = this.platform.os() === 'mac';
    return WHEN_ROWS.filter(r => !r.trigger && r.form.kind !== 'own' && this.status.lists(r.group) && !(r.notOnMac && mac));
  });

  conditionListOpened(): void {
    this.place_ = this.selection;
    this.closeLists();
    this.picking.set(true);
  }
  conditionListClosed(): void {
    this.picking.set(false);
    setTimeout(() => this.leaveIfLeft());
  }

  pickCondition(row: ListRow): void {
    const choice = startOf(row as WhenRow);
    this.place(this.place_.start);
    if (choice.row.form.kind === 'state' && !choice.row.args.length) this.writeCondition(choice);
    else this.asking.set({ kind: 'condition', choice });
  }

  private writeCondition(choice: WhenChoice): void {
    const text = this.draft();
    this.apply(insertCondition(text, this.place_, conditionOf(choice)), false);
    this.area().nativeElement.focus();
  }

  // ── what still needs choosing ─────────────────────────────────────────────
  readonly asking = signal<Asking | null>(null);
  readonly askingRow = computed(() => { const a = this.asking(); return a?.kind === 'value' ? a.value.row! : a?.choice.row; });
  readonly askingGroup = computed(() => ROW_GROUPS.find(g => g.id === this.askingRow()?.group)?.label ?? '');
  readonly askingName = computed(() => {
    const a = this.asking();
    return a?.kind === 'value' ? a.value.title.replace(/ you choose$/, '') + (a.value.property ? ` — ${a.value.property}` : '') : a?.choice.row.name ?? '';
  });
  readonly askingReady = computed(() => {
    const a = this.asking();
    return !!a && (a.kind === 'value' ? complete(a.value.row!, a.args) : finished(a.choice));
  });
  readonly askingCode = computed(() => {
    const a = this.asking();
    if (!a) return '';
    if (a.kind === 'condition') return conditionOf(a.choice).replace(/ && false$/, '');
    const { row } = a.value;
    const code = fill(row!.expr, a.args, row!.args);
    return this.mode() === 'text' ? `{{ ${code} }}` : code;
  });

  setArg(spec: ArgSpec, chosen: string): void {
    const a = this.asking();
    if (a?.kind !== 'value') return;
    const specs = a.value.row!.args;
    const args = { ...a.args, [spec.id]: chosen };
    for (const later of specs.slice(specs.indexOf(spec) + 1)) delete args[later.id];
    this.asking.set({ ...a, args });
  }
  setChoice(choice: WhenChoice): void { this.asking.set({ kind: 'condition', choice }); }

  insertAsked(): void {
    const a = this.asking();
    if (!a || !this.askingReady()) return;
    this.asking.set(null);
    if (a.kind === 'condition') this.writeCondition(a.choice);
    else this.write(a.value, this.place_, fill(a.value.row!.expr, a.args, a.value.row!.args));
  }

  /** Back to the list it was picked from. */
  backToList(): void {
    const value = this.asking()?.kind === 'value';
    this.asking.set(null);
    const area = this.area().nativeElement;
    area.focus();
    area.setSelectionRange(this.place_.start, this.place_.end);
    if (value) {
      const group = this.group();
      const query = this.query();
      this.browse();
      this.group.set(group);
      this.search(query);
    }
  }

  closeAsking(): void {
    if (!this.asking()) return;
    this.asking.set(null);
    this.area().nativeElement.focus();
  }

  closeLists(): void {
    this.typing = null;
    this.matches.set([]);
    this.browsing.set(false);
  }

  private reveal(id: string): void { requestAnimationFrame(() => document.getElementById(id)?.scrollIntoView({ block: 'nearest' })); }

  /** Puts the anchor of the lists at a place in the text, once that has been drawn. */
  private place(at: number): void {
    requestAnimationFrame(() => {
      const before = this.draft().slice(0, at).split('\n');
      const line = this.back().nativeElement.querySelectorAll<HTMLElement>('.txt')[before.length - 1];
      if (!line) return;
      let left = before[before.length - 1].length;
      const range = document.createRange();
      range.selectNodeContents(line);
      const walker = document.createTreeWalker(line, NodeFilter.SHOW_TEXT);
      for (let node = walker.nextNode(); node; node = walker.nextNode()) {
        const length = node.textContent!.length;
        if (left <= length) {
          range.setStart(node, left);
          break;
        }
        left -= length;
      }
      range.collapse(true);
      const rect = range.getClientRects()[0] ?? line.getBoundingClientRect();
      const frame = this.back().nativeElement.getBoundingClientRect();
      this.anchor.set({ left: rect.left - frame.left, top: rect.top - frame.top, height: rect.height || 20 });
      requestAnimationFrame(() => this.matchOverlay()?.overlayRef?.updatePosition());
    });
  }
}
