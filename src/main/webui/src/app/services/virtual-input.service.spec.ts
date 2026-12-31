import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { VirtualInputService } from './virtual-input.service';

describe('VirtualInputService', () => {
  const SERIAL = 'midi:virtual:1';
  const URL = '/api/midi/virtual/midi%3Avirtual%3A1/input';
  let service: VirtualInputService;
  let http: HttpTestingController;

  beforeEach(() => {
    jasmine.clock().install();
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(VirtualInputService);
    http = TestBed.inject(HttpTestingController);
  });
  afterEach(() => jasmine.clock().uninstall());

  /** The one request under way: what it says, answered. */
  const answer = () => {
    const request = http.expectOne(URL);
    request.flush(null);
    return request.request.body;
  };

  it('sends one at a time, in order, and only the newest position of a drag', () => {
    service.send(SERIAL, 2, 'grab');
    service.send(SERIAL, 2, 'move', 10);
    service.send(SERIAL, 2, 'move', 20);
    service.send(SERIAL, 2, 'move', 30);
    service.send(SERIAL, 2, 'letGo');
    expect(answer().kind).toBe('grab');
    expect(answer()).toEqual({ control: 2, kind: 'move', value: 30 });
    expect(answer().kind).toBe('letGo');
    http.verify();
  });

  it('adds up the steps that wait', () => {
    service.send(SERIAL, 3, 'turn', 1);
    service.send(SERIAL, 3, 'turn', 1);
    service.send(SERIAL, 3, 'turn', 2);
    expect(answer().value).toBe(1);
    expect(answer().value).toBe(3);
  });

  it('says every second that a control is held, until it is let go of', () => {
    service.send(SERIAL, 1, 'press');
    answer();
    jasmine.clock().tick(1001);
    expect(answer()).toEqual({ control: 1, kind: 'hold', value: undefined });
    service.send(SERIAL, 1, 'release');
    answer();
    jasmine.clock().tick(3000);
    http.verify();
  });

  it('goes on after a refusal', () => {
    service.send(SERIAL, 1, 'press');
    service.send(SERIAL, 1, 'release');
    http.expectOne(URL).flush('gone', { status: 400, statusText: 'Bad Request' });
    http.verify();
    service.send(SERIAL, 1, 'press');
    expect(answer().kind).toBe('press');
  });
});
