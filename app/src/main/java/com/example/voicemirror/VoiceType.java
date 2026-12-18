package com.example.voicemirror;

enum VoiceType {
    CHILD(R.string.voice_child, true, 1.18f),
    TEEN(R.string.voice_teen, true, 1.08f),
    MALE(R.string.voice_male, false, 0.98f),
    FEMALE(R.string.voice_female, true, 1.00f),
    ELDERLY(R.string.voice_elderly, false, 0.86f);

    final int labelRes;
    final boolean useFemaleModel;
    final float speechSpeed;

    VoiceType(int labelRes, boolean useFemaleModel, float speechSpeed) {
        this.labelRes = labelRes;
        this.useFemaleModel = useFemaleModel;
        this.speechSpeed = speechSpeed;
    }
}
