import { screenColors } from './template-model';

describe('screenColors', () => {
  it('gives a display without colors the app\'s, lighter in light', () => {
    const colors = screenColors({ kind: 'display' })!;
    expect(colors.dark.background).toBe('#0A1A12');
    expect(colors.light.background).toBe('#D3E8DB');
  });

  it('keeps a display\'s own colors in light until it has some for light', () => {
    const own = { kind: 'display', buttonColor: '#1D3FCB', lightColor: '#F2F6FF' };
    expect(screenColors(own)!.light).toEqual({ background: '#1D3FCB', text: '#F2F6FF' });
    const both = screenColors({ ...own, inLight: { background: '#C3D2FC', text: '#1A2F86' } })!;
    expect(both.light).toEqual({ background: '#C3D2FC', text: '#1A2F86' });
    expect(both.dark).toEqual({ background: '#1D3FCB', text: '#F2F6FF' });
  });

  it('knows no screen colors for another control', () => {
    expect(screenColors({ kind: 'button', buttonColor: '#1D3FCB' })).toBeNull();
  });
});
