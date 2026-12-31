import { overlayIconImageSrc, uprightFader } from './device-visual.util';

describe('overlayIconImageSrc', () => {
  it('shows an inline picture as is', () => {
    expect(overlayIconImageSrc('data:image/png;base64,AAAA')).toBe('data:image/png;base64,AAAA');
  });

  it('has the backend render a file on this computer', () => {
    expect(overlayIconImageSrc('C:\\icons\\mic.png')).toBe('/api/icons?path=C%3A%5Cicons%5Cmic.png&size=64');
    expect(overlayIconImageSrc('file:///C:/icons/mic.png')).toBe('/api/icons?path=C%3A%2Ficons%2Fmic.png&size=64');
  });

  it('loads no address or network path', () => {
    for (const value of ['http://example.com/a.png', 'https://example.com/a.png', '//example.com/a.png', '/api/settings',
      '\\\\host\\share\\a.png', 'file://host/share/a.png', 'file:////host/share/a.png', 'data:text/html,x', 'httpd', 'Spotify']) {
      expect(overlayIconImageSrc(value)).withContext(value).toBeUndefined();
    }
  });
});

describe('uprightFader', () => {
  it('leaves one that stands as it is', () => {
    expect(uprightFader({ x: 5, y: 6, w: 10, h: 40, rotation: 30 })).toEqual({ x: 5, y: 6, w: 10, h: 40, rotation: 30 });
  });

  it('turns one that is wider than high a quarter, in the same place', () => {
    expect(uprightFader({ x: 10, y: 50, w: 40, h: 10 })).toEqual({ x: 25, y: 35, w: 10, h: 40, rotation: 90 });
  });
});
