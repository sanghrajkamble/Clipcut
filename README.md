name: Build APK
on: [push, workflow_dispatch]
jobs:
  apk:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - run: unzip -o Clipcut-source-v0.5.zip
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: 17
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.9'
      - run: gradle -p Vynora assembleDebug
      - uses: actions/upload-artifact@v4
        with:
          name: Clipcut-APK
          path: Vynora/app/build/outputs/apk/debug/app-debug.apk
