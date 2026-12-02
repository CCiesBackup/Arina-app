import { Component } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';
import { provideRouter, RouterOutlet } from '@angular/router';
import { Brand } from '../../shared/brand';
import { ConsolePage } from './console';
@Component({ selector: 'study-root', imports: [Brand, RouterOutlet], template: '<uni-brand/><router-outlet/>' })
class Root {}
void bootstrapApplication(Root, {providers: [provideRouter([
  {path: '', component: ConsolePage, data: {tab: 'overview'}},
  {path: 'sitzungen', component: ConsolePage, data: {tab: 'sessions'}},
  {path: 'sitzungen/:id', component: ConsolePage, data: {tab: 'detail'}},
  {path: 'einstellungen', component: ConsolePage, data: {tab: 'settings'}},
  {path: '**', redirectTo: ''},
])]});
