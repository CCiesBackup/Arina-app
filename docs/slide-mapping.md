# PowerPoint to workflow mapping

The supplied macro-enabled PowerPoint contains 104 slides in presentation order. The workflow inserts the final background questionnaire before the treatment and includes two additional trials before the closing step.

| Slide | Workflow IDs | Purpose |
| --- | --- | --- |
| 1 | welcome | Study title and initial landing page |
| — | access | Six-digit participation code issued by the researcher |
| 2 | consent | Voluntary participation, external written consent, confidentiality, withdrawal, duration and compensation |
| 3 | compensation | Separate compensation form and email instructions |
| 4 | procedure | Study outline. The introduction sentence names the topic assigned to the participant |
| — | demographics | Final background questionnaire |
| 5–14 | explanation-5 through explanation-14 | Gruppe 1 introduction to iconicity, strategies, sign parameters and guessing guidance |
| 15 | task | Mandatory shared instructions, including same-page answer, spontaneous guessing and no feedback. Videos play once automatically and offer an explicit replay button |
| 16–17 | example-1 through example-2 | Two practice videos, each with a required answer on the same step |
| 18 | trial-intro | Shared introduction to the main task |
| 19–103 | study-1 through study-85 | 85 experimental videos, in slide order, each with its answer on the same step |
| — | study-86, study-87 | Two additional experimental videos |
| 104 | complete | Closing text and reminder to send the signed consent and compensation forms |

The full deck contains 93 embedded clips. Six demonstrate explanation strategies on slides 7–12 and use the files `explanation-7.mp4` through `explanation-12.mp4`. Illustration PNGs from slides 7–11 accompany their corresponding clips. Slide 13 presents its four parameters in a numbered list with the shared note directly below. The other clips are the two practice trials and 85 main trials.

The deck provides no experimental meanings, final questionnaire, signed consent form, or payment form. The consent and payment documents remain part of the researcher's external appointment procedure. Real mode checks that configured media are complete, that no development clip is reused for trials, and that the questionnaire has been marked final after review. Missing slots use the development clip in rehearsal mode. Configure the practice and main clips separately as described in the researcher guide.

The age question uses four ranges starting at age 18. Participants sign the consent form separately from the app.

Workflow 1.2.0 groups content into headings, lists, and notes. New sessions use the revised pages. Resumed sessions and their exports retain the workflow version recorded at session creation.

Workflow 1.4.0 adds the Gruppe 2 introduction from `5-15-pttx.pptx` immediately after the background questionnaire. Slides 1–11 map to `group-2-intro-1` through `group-2-intro-11`. Slides 3–8 use the six supplied illustrations, and slide 9 uses a numbered summary. The shared instructions follow either introduction.
