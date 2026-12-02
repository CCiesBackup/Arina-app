# Study video directory

This folder is mounted read-only in the backend. Video files are excluded from Git. Keep development footage here as `development.mp4`. Its source is `ppt/media/media1.mp4` in the supplied test presentation.

- Explanation slides 7–12 use `explanation-7.mp4` through `explanation-12.mp4`. The original clips are `ppt/media/media1.mp4` through `ppt/media/media6.mp4` in the full PowerPoint archive.
- Practice uses `example-1.mp4` and `example-2.mp4`.
- Main trials use `study-<meaning>-<number>.mp4`, numbered 1–85 in presentation order. Hyphens in the meaning become spaces. Use a manifest override for literal hyphens or other ambiguous labels.
- Actual study files must be codec-compatible with no identifying media metadata. See the [researcher guide](../docs/researcher-guide.de.md).
