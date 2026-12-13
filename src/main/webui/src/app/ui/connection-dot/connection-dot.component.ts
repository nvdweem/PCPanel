import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { StatusDotComponent, StatusKind } from '../status-dot/status-dot.component';

export type ConnState = 'connected' | 'connecting' | 'reconnecting';

const LABELS: Record<ConnState, string> = { connected: 'Connected', connecting: 'Connecting', reconnecting: 'Reconnecting' };

/** The backend connection as a dot before the device name: green when connected, a spinner while (re)connecting.
 *  Hovering it names the state. */
@Component({
  selector: 'pc-connection-dot',
  standalone: true,
  imports: [StatusDotComponent],
  template: `<pc-status-dot [kind]="kind()" [size]="8"></pc-status-dot>`,
  host: { '[attr.title]': 'label()', '[attr.aria-label]': 'label()', role: 'status' },
  styles: [`:host { display: inline-flex; align-items: center; margin-right: 2px; }`],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ConnectionDotComponent {
  readonly state = input<ConnState>('connected');
  readonly label = computed(() => LABELS[this.state()]);
  readonly kind = computed<StatusKind>(() => { const s = this.state(); return s === 'connected' ? 'ok' : s; });
}
