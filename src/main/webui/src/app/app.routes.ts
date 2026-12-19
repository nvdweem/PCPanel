import { Routes } from '@angular/router';

export const routes: Routes = [
  { path: '', loadComponent: () => import('./pages/home/home.component').then(m => m.HomeComponent) },
  { path: 'control/:serial/:index', loadComponent: () => import('./pages/control/control.component').then(m => m.ControlComponent) },
  {
    path: 'midi/templates/:id',
    loadComponent: () => import('./pages/template-builder/template-builder.component').then(m => m.TemplateBuilderComponent),
    canDeactivate: [(page: { canLeave(): boolean | Promise<boolean> }) => page.canLeave()],
  },
  { path: 'settings', loadComponent: () => import('./pages/settings/settings.component').then(m => m.SettingsComponent) },
  { path: '**', redirectTo: '' },
];
