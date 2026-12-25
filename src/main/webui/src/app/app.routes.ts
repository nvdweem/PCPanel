import { Routes } from '@angular/router';

/** A page that may hold unsaved edits, asked before it is left. */
interface EditingPage { canLeave(): boolean | Promise<boolean>; }

export const routes: Routes = [
  { path: '', loadComponent: () => import('./pages/home/home.component').then(m => m.HomeComponent) },
  { path: 'control/:serial/:index', loadComponent: () => import('./pages/control/control.component').then(m => m.ControlComponent) },
  {
    path: 'midi/templates/:id',
    loadComponent: () => import('./pages/template-builder/template-builder.component').then(m => m.TemplateBuilderComponent),
    canDeactivate: [(page: EditingPage) => page.canLeave()],
  },
  { path: 'settings', pathMatch: 'full', redirectTo: 'settings/general' },
  {
    path: 'settings/:tab',
    loadComponent: () => import('./pages/settings/settings.component').then(m => m.SettingsComponent),
    canDeactivate: [(page: EditingPage) => page.canLeave()],
    // Going to another tab stays on the page, so it is not asked then.
    runGuardsAndResolvers: () => false,
  },
  { path: '**', redirectTo: '' },
];
