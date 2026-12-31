/** Whether device `serial` is a virtual one, used with the mouse, as VirtualDevices.java tells. */
export function isVirtual(serial: string | null | undefined): boolean {
  return !!serial?.startsWith('midi:virtual:');
}
