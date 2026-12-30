/** How long a change waits for the next one, such as the next step of a dragged slider. */
const PAUSE_MS = 400;

export interface AutosavePage {
  /** Whether there are edits that aren't saved. */
  dirty(): boolean;
  /** Saves the edits as they are when it is called; false when that failed. */
  save(): Promise<boolean>;
  /** What comes next is an undo step of its own. */
  checkpoint(): void;
}

/**
 * Saves a page's edits by itself: a moment after a click or a drag, and what is typed once the field is left, so half an
 * address or password is never saved. Successive changes of one setting are one undo step.
 */
export class Autosave {
  private timer: ReturnType<typeof setTimeout> | null = null;
  /** Something is being typed. */
  private typing = false;
  private setting: string | null = null;
  private busy = false;
  private queue: Promise<boolean> = Promise.resolve(true);

  constructor(private readonly page: AutosavePage) {}

  /** `setting` is about to change. */
  edit(setting: string): void {
    if (this.setting !== null && this.setting !== setting) {
      if (this.page.dirty()) void this.flush(); // starts with the edits so far, unless an earlier save is still running
      this.enqueue(async () => { this.page.checkpoint(); return true; });
    }
    this.setting = setting;
    this.stopTimer();
    if (!this.typing) this.timer = setTimeout(() => void this.flush(), PAUSE_MS);
  }

  /** A character was typed in a field of the page. */
  typed(): void {
    this.typing = true;
    this.stopTimer();
  }

  /** The field is left, or Enter was pressed. */
  typingDone(): void {
    if (this.typing) void this.flush();
  }

  /** Saves now what is not saved yet; false when that failed. */
  flush(): Promise<boolean> {
    this.stopTimer();
    this.typing = false;
    return this.enqueue(() => this.page.dirty() && !this.typing ? this.page.save() : Promise.resolve(true));
  }

  /** The page shows other settings now, after an undo for example: forget the edits on the way. */
  reset(): void {
    this.stopTimer();
    this.typing = false;
    this.setting = null;
  }

  private stopTimer(): void {
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
  }

  /** One at a time, in order; right away when nothing is running. */
  private enqueue(step: () => Promise<boolean>): Promise<boolean> {
    const run = async (): Promise<boolean> => {
      this.busy = true;
      try {
        return await step();
      } finally {
        this.busy = false;
      }
    };
    return this.queue = this.busy ? this.queue.then(run, run) : run();
  }
}

/** `now` with what `edited` has different from `before`. */
export function withEdits<T extends object>(now: T, before: T, edited: T): T {
  const result = { ...now };
  for (const key of Object.keys(edited) as (keyof T)[]) {
    if (JSON.stringify(edited[key]) !== JSON.stringify(before[key])) result[key] = edited[key];
  }
  return result;
}
