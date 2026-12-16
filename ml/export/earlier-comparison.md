## Earlier comparison (models run of 2026-12-16, every candidate)

From https://github.com/ahmedshakshak/ghadd/actions/runs/49817505769, the last run with `compare_candidates`. Newer runs measure only the shipped models; run the
workflow by hand with `compare_candidates` to refresh these tables. CPU ms came from a slower runner than
usual; compare rows within a table only.

### Body gender classifier: Open Images V7 test crops

| Candidate | License | Params (M) | Input | Zero-shot acc | Linear acc | Shipped file acc | Linear small / partial | MB | CPU ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| pe-core-t16-224 | Apache-2.0 | 6.1 | 224 | 85.8% | 87.8% | 87.5% | 84.9% / 88.1% | 7.1 | 20.2 |
| pe-core-t16-384 | Apache-2.0 | 6.1 | 384 | 89.1% | 90.8% | 89.7% | 91.8% / 89.9% | 7.5 | 68.1 |
| tinyclip-vit-8m-16 | MIT | 8.3 | 224 | 86.4% | 89.4% | 90.2% | 84.9% / 89.5% | 9.2 | 21.3 |
| pe-core-s16-224 | Apache-2.0 | 23.6 | 224 | 91.3% | 90.8% | 90.4% | 86.3% / 90.1% | 25.0 | 58.4 |
| pe-core-s16-384 | Apache-2.0 | 23.8 | 384 | 94.2% | 94.4% | 94.4% | 94.5% / 94.1% | 25.7 | 193.4 |
| tinyclip-vit-39m-16 | MIT | 38.6 | 224 | 93.6% | 94.5% | 94.6% | 94.5% / 94.0% | 40.2 | 84.7 |
| tinyclip-vit-40m-32 | MIT | 39.7 | 224 | 91.5% | 92.0% | 92.1% | 89.0% / 92.0% | 41.1 | 23.8 |
| openclip-vit-b-32 | MIT | 87.8 | 224 | 92.6% | 90.6% | 90.7% | 91.8% / 90.4% | 89.7 | 48.5 |

### Face detectors

| Detector | Input | MB | FairFace found | FairFace small found | Person crops with a face | Median IoU with MediaPipe | CPU ms |
| --- | --- | --- | --- | --- | --- | --- | --- |
| blazeface-short-range | 128 | 0.23 | 100.0% | 100.0% | 74.5% | 0.95 | 0.71 |
| blazeface-full-range | 192 | 1.08 | 96.9% | 96.1% | 61.1% | 0.96 | 2.13 |

### Face gender: FairFace validation faces

| Candidate | License | Params (M) | Input | Zero-shot | Linear | Shipped file | Small faces | Women / men | Middle Eastern | Sure answers (share, accuracy) | MB | CPU ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| pe-core-t16-224 | Apache-2.0 | 6.1 | 224 | 88.7% | 90.7% | 90.3% | 88.9% | 89.7% / 90.9% | 95.3% | 69.2%, 97.0% | 7.1 | 20.2 |
| tinyclip-vit-8m-16 | MIT | 8.3 | 224 | 91.1% | 92.2% | 92.1% | 87.8% | 91.6% / 92.6% | 95.3% | 76.8%, 97.8% | 9.2 | 21.2 |
| tinyclip-vit-39m-16 | MIT | 38.6 | 224 | 96.4% | 96.5% | 96.5% | 94.8% | 96.5% / 96.4% | 97.7% | 91.2%, 98.6% | 40.2 | 84.5 |

### Face gender candidates with the shipped fusion settings (24 px, 0.95, 0.8)

| Candidate | Crops | Usable faces | Face accuracy | Body accuracy, same crops | Women: wrong reveal | Women: over-hide | Men: wrong reveal | Men: over-hide |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| pe-core-t16-224 | Open Images | 670 | 85.4% | 96.1% | 0.0% | 54.8% | 0.0% | 46.0% |
| pe-core-t16-224 | portraits | 1000 | 88.6% | 97.4% | 0.2% | 29.4% | 1.4% | 29.8% |
| tinyclip-vit-8m-16 | Open Images | 670 | 88.1% | 96.1% | 0.2% | 54.6% | 0.0% | 47.0% |
| tinyclip-vit-8m-16 | portraits | 1000 | 90.9% | 97.4% | 0.2% | 25.8% | 1.0% | 22.2% |
| tinyclip-vit-39m-16 | Open Images | 670 | 94.3% | 96.1% | 0.2% | 44.0% | 0.4% | 39.6% |
| tinyclip-vit-39m-16 | portraits | 1000 | 95.7% | 97.4% | 0.4% | 14.0% | 1.0% | 11.6% |
| body only | Open Images | - | - | - | 0.2% | 58.4% | 0.0% | 48.2% |
| body only | portraits | - | - | - | 0.0% | 33.4% | 0.2% | 41.0% |
