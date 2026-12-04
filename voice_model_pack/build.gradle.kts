plugins {
    id("com.android.asset-pack")
}

// The English speech model for voice-to-text (about 78 MB). On demand: Google Play downloads it the first time
// someone uses voice-to-text, so it is not part of the install and the app still needs no INTERNET permission.
// Sideloaded and plain debug APKs cannot fetch it. To try the download locally: build the bundle, then
//   bundletool build-apks --local-testing --bundle=<aab> --output=app.apks && bundletool install-apks --apks=app.apks
assetPack {
    packName.set("voice_model_pack")
    dynamicDelivery {
        deliveryType.set("on-demand")
    }
}
