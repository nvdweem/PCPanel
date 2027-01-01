import { inOrder } from './selected-device.service';

describe('inOrder', () => {
  const devices = ['a', 'b', 'c'].map(serial => ({ serial }));
  const serials = (order: string[]) => inOrder(devices, order).map(d => d.serial);

  it('lists the devices in the order the user gave them', () => {
    expect(serials(['c', 'a', 'b'])).toEqual(['c', 'a', 'b']);
  });

  it('keeps a device without a place after the others, as it came', () => {
    expect(serials(['c'])).toEqual(['c', 'a', 'b']);
    expect(serials([])).toEqual(['a', 'b', 'c']);
  });

  it('passes over a device that is no longer there', () => {
    expect(serials(['gone', 'b'])).toEqual(['b', 'a', 'c']);
  });
});
