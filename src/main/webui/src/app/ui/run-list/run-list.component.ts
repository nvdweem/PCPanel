import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** What the actions being agreed to run on this PC, one entry each, never cut short: long entries wrap and the list scrolls. */
@Component({
  selector: 'pc-run-list',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <ul tabindex="0">
      @for (line of lines(); track $index) { <li>{{ line }}</li> }
    </ul>
  `,
  styles: [`
    :host { display: block; }
    ul {
      margin: 8px 0 0; padding: 10px 12px; list-style: none; max-height: 40vh; overflow: auto;
      background: var(--input-bg, rgba(0,0,0,.25)); border: 1px solid var(--raised-line); border-radius: var(--r-md, 8px);
      font-family: var(--font-mono); font-size: 12px; line-height: 1.5; color: var(--text-soft);
    }
    li { white-space: pre-wrap; overflow-wrap: anywhere; }
    li + li { margin-top: 8px; padding-top: 8px; border-top: 1px solid var(--raised-line); }
  `],
})
export class RunListComponent {
  readonly lines = input.required<string[]>();
}
