import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Command, Commands } from '../../models/generated/backend.types';
import { addPasted } from './action-clipboard.service';
import { CommandPickerComponent } from './command-picker.component';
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

  it('lists what was copied on top, and only offers what fits', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const rowFor = (copied: Commands) => {
      const fixture = TestBed.createComponent(CommandPickerComponent);
      fixture.componentRef.setInput('kind', 'button');
      fixture.componentRef.setInput('pasteOn', 'a');
      fixture.componentInstance.copied.set(copied);
      return fixture.componentInstance.pasteRow()[0];
    };
    expect(rowFor(slot('allAtOnce')).unsupported).toBeTrue();
    expect(rowFor(slot('allAtOnce', only('dial'))).unsupported).toBeTrue();
    expect(rowFor(slot('allAtOnce', only('dial'), only('button'))).unsupported).toBeFalse();
  });
});
