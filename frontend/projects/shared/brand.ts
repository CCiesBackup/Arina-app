import { Component } from '@angular/core';

@Component({
  selector: 'uni-brand',
  template: `
    <a class="skip" href="#main">Zum Inhalt</a>
    <header class="university">
      <div class="university-inner">
        <span class="university-mark">
          <img class="uhh" src="/assets/uhh.svg" width="392" height="127" alt="Universität Hamburg">
        </span>
        <span class="faculty"><span>Fakultät für</span> <strong>Geisteswissenschaften</strong></span>
        <ng-content />
      </div>
    </header>
  `,
})
export class Brand {}
