import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ShownFace, ShowsFaceComponent } from './shows-face.component';

describe('ShowsFaceComponent', () => {
  function create(value: ShownFace) {
    TestBed.configureTestingModule({ imports: [ShowsFaceComponent], providers: [provideHttpClient(), provideHttpClientTesting()] });
    const fixture = TestBed.createComponent(ShowsFaceComponent);
    fixture.componentRef.setInput('fallback', 'As otherwise');
    fixture.componentRef.setInput('context', { serial: 's', control: 3, slot: 'press' });
    fixture.componentRef.setInput('value', value);
    const saved: ShownFace[] = [];
    fixture.componentInstance.valueChange.subscribe(v => { saved.push(v); fixture.componentRef.setInput('value', v); });
    return { fixture, face: fixture.componentInstance, saved };
  }

  it('stays on Text while nothing is typed yet, also in place of an icon', () => {
    const { face, saved } = create({ icon: 'volume-x' });
    expect(face.choice()).toBe('volume-x');
    face.choose(face.textChoice);
    expect(saved).toEqual([{}]);
    expect(face.choice()).toBe(face.textChoice);
    face.setText('Muted');
    expect(saved.at(-1)).toEqual({ text: 'Muted' });
    face.choose('mic');
    expect(saved.at(-1)).toEqual({ icon: 'mic' });
    face.choose('');
    expect(face.choice()).toBe('');
  });

  it('shows another control as it is', () => {
    const { fixture, face } = create({});
    face.choose(face.textChoice);
    fixture.componentRef.setInput('context', { serial: 's', control: 4, slot: 'press' });
    expect(face.choice()).toBe('');
  });
});
