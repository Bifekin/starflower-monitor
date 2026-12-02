# Third-party components

- PP-OCRv4 detection and recognition models are reused from the existing RapidOCR 1.4.4 installation. PaddleOCR/RapidOCR use the Apache License 2.0. Model weights are not retrained or modified.
- ONNX Runtime Android 1.24.3, Microsoft, MIT License.
- `planet-marker.png` is a local game screenshot crop used solely to recognize the user's target fruit.

License texts are bundled under `app/src/main/assets/licenses/`. OCR runs locally; no cloud OCR service is used. The application requests Internet permission for optional SMTP reminders, server uploads and remote viewing.
