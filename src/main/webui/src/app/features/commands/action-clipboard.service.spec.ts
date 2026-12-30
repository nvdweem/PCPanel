import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Command, Commands } from '../../models/generated/backend.types';
import { ActionClipboardService, addPasted } from './action-clipboard.service';
import { COMMANDS } from './command-catalog';

describe('action clipboard', () => {
  const only = (kind: 'dial' | 'button') => COMMANDS.find(c => c.kinds.length === 1 && c.kinds[0] === kind)!.buildEmpty() as unknown as Command;
  const slot = (type: Commands['type'], ...commands: Command[]): Commands => ({ type, commands });

  it('adds the pasted actions that fit after the ones there', () => {
    const there = only('button');
    const result = addPasted(slot('allAtOnce', there), slot('sequential', only('dial'), only('button')), 'button');
    expect(result).toEqual(slot('allAtOnce', there, only('button')));
  });

  it('gives an empty slot the way the actions ran', () => {
    expect(addPasted(slot('allAtOnce'), slot('sequential', only('button')), 'button').type).toBe('sequential');
  });

  it('asks for the actions last copied when the clipboard can\'t be read', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    spyOn(navigator.clipboard, 'readText').and.rejectWith(new Error('refused'));
    const answer = { actions: slot('allAtOnce'), runs: [], incomplete: false };
    const read = TestBed.inject(ActionClipboardService).read('a');
    await new Promise(resolve => setTimeout(resolve));
    const request = TestBed.inject(HttpTestingController).expectOne('/api/action-clipboard/paste');
    expect(request.request.body).toEqual({ serial: 'a', text: undefined });
    request.flush(answer);
    expect(await read).toEqual(answer);
  });
});
