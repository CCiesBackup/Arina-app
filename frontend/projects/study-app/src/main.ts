import { Component } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';
import { provideRouter, RouterOutlet } from '@angular/router';
import { StudyPage } from './study';

@Component({ selector: 'study-root', imports: [RouterOutlet], template: '<router-outlet/>' })
class Root {}

void bootstrapApplication(Root, {
  providers: [provideRouter([{ path: '', component: StudyPage }, { path: '**', redirectTo: '' }])],
});
