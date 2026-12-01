# Mac как периферия

Телефон остаётся телефоном: пишет, расшифровывает локально, говорит с DeepSeek. Mac берёт на себя
маленькие модели, которые не хочется держать в APK и крутить на Kirin.

## Голос Джарвиса

`tts-server.py` — сервер на 60-мегабайтной модели Piper (`ru_RU-irina-medium`) через sherpa-onnx.

```bash
python3 -m venv ~/.jarvis-tts && source ~/.jarvis-tts/bin/activate
pip install sherpa-onnx numpy

mkdir -p ~/models && cd ~/models
curl -LO https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-ru_RU-irina-medium.tar.bz2
tar xjf vits-piper-ru_RU-irina-medium.tar.bz2
curl -LO https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/espeak-ng-data.tar.bz2
tar xjf espeak-ng-data.tar.bz2

python3 tts-server.py --model ~/models/vits-piper-ru_RU-irina-medium --data ~/models/espeak-ng-data
```

В браузере `http://localhost:8080` отвечает `jarvis-tts ok`. В приложении: Настройки → «Голос
Джарвиса» → `http://<ip-мака>:8080`. Если сервер недоступен, приложение молча возвращается к
системному голосу — запись и ответы не ломаются.

## Что ещё можно повесить на Mac

- **Кто говорил (диаризация)**: sherpa-onnx на Mac разбирает `Download/Запись/расшифровки/*.txt`
  и WAV, возвращает список «кто когда»; приложение подмешивает метки в текст.
- **Недельные отчёты и индексы**: файлы уже публикуются в `Download/Запись`, Mac может забирать их
  по SSH/Syncthing и строить что угодно, не нагружая телефон.

Мозг при этом остаётся DeepSeek: Mac — только периферия.
