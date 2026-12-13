import { computed, Resource } from '@angular/core';

/**
 * Makes a resource's `value()` read `undefined` while it is in error, instead of throwing. A throwing read inside a
 * template aborts that change detection pass, so one failing endpoint would leave the rest of the page stale. Reads
 * of the error itself (`status()`, `error()`) are unchanged; `hasValue()` follows the new `value()`.
 */
export function safeResource<R extends Resource<unknown>>(ref: R): R {
  const read = ref.value;
  const safe = computed(() => ref.status() === 'error' ? undefined : read());
  // The writable resources hang their setters on the value signal itself.
  Object.assign(safe, { set: (read as any).set, update: (read as any).update, asReadonly: (read as any).asReadonly });
  Object.defineProperty(ref, 'value', { value: safe, configurable: true, writable: true });
  return ref;
}
