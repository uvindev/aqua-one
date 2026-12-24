# Three-wheeler model: the route

1.1 builds only the training pictures (brief E1: "Export frames" on a starred clip). No training runs in the app. This file sets out how a three-wheeler detector gets built later and when it may replace the current one.

## The detector family changes

The Link app detects with EfficientDet-Lite0 int8. MediaPipe Model Maker can't retrain that model.

Model Maker's object detector retrains only these four specs (`SupportedModels` in `model_spec.py`, read 2026-12-23):

| Enum | Backbone | Input |
|---|---|---|
| `MOBILENET_V2` | MobileNetV2 | 256×256 |
| `MOBILENET_V2_I320` | MobileNetV2 | 320×320 |
| `MOBILENET_MULTI_AVG` | MobileNet-MultiHW-AVG | 256×256 |
| `MOBILENET_MULTI_AVG_I384` | MobileNet-MultiHW-AVG | 384×384 |

EfficientDet does not appear in that file. So a three-wheeler model built with Model Maker swaps the detector family. Its labels, speed and heat on the Pixel 8a must all be measured again: the Pixel checks in `tasks/todo.md` cover only EfficientDet-Lite0 and SSD MobileNetV2.

Source: https://raw.githubusercontent.com/google-ai-edge/mediapipe/master/mediapipe/model_maker/python/vision/object_detector/model_spec.py

## Data

Model Maker loads COCO from a folder (`Dataset.from_coco_folder` in `dataset.py`, read 2026-12-23):

```
<data_dir>/
  images/
    <file0>.jpg
  labels.json
```

Category id 0 is reserved for `background`. The frame export writes one JPEG per second and a COCO file with the images listed, no annotations, and one category: id 1, `three-wheeler`. Unzipped into that layout, with the COCO file as `labels.json`, it is ready to label.

Source: https://raw.githubusercontent.com/google-ai-edge/mediapipe/master/mediapipe/model_maker/python/vision/object_detector/dataset.py

Two sources of pictures:

1. **Our own labelled frames**, from starred clips.
2. **Public three-wheeler and rickshaw sets under CC BY 4.0.** Every set used goes in the attribution list below.

### Attribution list

Only sets whose licence was read on the set's own page go here.

| Set | Authors | Licence | Page | Notes |
|---|---|---|---|---|
| Auto-RickshawImageBD: An Image Dataset for Auto-Rickshaw Detection | Diponker Roy, Sudipto Das, Nirjhar Singha, Fahim Shakil, Abdullah Ashik, Aniket Joarder, Muhammad Ibrahim | CC BY 4.0 (read 2026-12-23) | https://data.mendeley.com/datasets/bg6wvvhsjh/1 (DOI 10.17632/bg6wvvhsjh.1) | 1,331 images from Bangladesh. Two classes: auto-rickshaw and other vehicles. YOLO format, so it needs converting to COCO. The authors ask for their paper to be cited. |

Checked and left out:

- `shravya11/tuk-tuk-detection` on Hugging Face. The card is tagged CC BY 4.0, but two of its five parts are Google Search images whose licence is listed as "Unknown / Web Collection". https://huggingface.co/datasets/shravya11/tuk-tuk-detection
- Roboflow Universe sets: "three wheeler" (`pose-fwzgc`) and "Auto rickshaw" (`object-h7949`). Search results list them as CC BY 4.0, but their pages returned 403, so the licence wasn't read. [UNVERIFIED] Read each licence page before any download.

### Never

- **CULane.** Its page says the set is for "non-commercial purposes", and you "may not use the dataset or any derivative work for commercial purposes". Aqua One becomes a product in M5. https://xingangpan.github.io/projects/CULane.html
- **IDD (India Driving Dataset).** Uvin's brief rules it out: its terms are non-commercial or research-only. The IDD download page says the licence is shown only before a download, so this doc couldn't quote it. [UNVERIFIED] https://idd.insaan.iiit.ac.in/dataset/download/

## The replacement rule

The new model replaces EfficientDet-Lite0 only if it beats it on our own labelled test frames. Keep those frames out of training.

Not set yet, and Uvin's call: the metric and threshold that count as "beats".
