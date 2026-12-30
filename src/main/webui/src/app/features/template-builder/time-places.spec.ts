import { timePlaces } from './template-model';

describe('timePlaces', () => {
  const places = (o: Parameters<typeof timePlaces>[0]) => timePlaces(o)?.map(c => c || '_').join('');

  it('counts from the right, spaces included', () => {
    expect(places({ recipe: 'sysex', pattern: 'F0 {segments:12} {dots:7} {dots:5} F7', timeFormat: 'HHmmss   ' })).toBe('___HHmmss___');
    expect(places({ recipe: 'mackieTimecode', timeFormat: 'HHmmss   ' })).toBe('_HHmmss___');
  });

  it('gives a colon a digit and a point none', () => {
    expect(places({ recipe: 'mackieTimecode', width: 6, timeFormat: 'HH:mm' })).toBe('_HH:mm');
    expect(places({ recipe: 'mackieTimecode', width: 5, timeFormat: 'HH.mm' })).toBe('_HH.mm');
  });

  it('is only for digits', () => {
    expect(timePlaces({ recipe: 'sysex', pattern: 'F0 {text:7} F7', timeFormat: 'HH:mm' })).toBeNull();
    expect(timePlaces({ recipe: 'mackieScribble' })).toBeNull();
  });
});
