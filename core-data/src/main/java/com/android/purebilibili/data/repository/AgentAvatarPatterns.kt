package com.android.purebilibili.data.repository

internal data class AgentAvatarPattern(
    val heightToWidth: Float,
    val maxDistance: Float,
    val features: String,
    val closePortrait: Boolean = false,
)

// Regional features derived from five reference illustrations. Each row has seven cells.
// A cell packs five four-bit means: blue, pale, skin, navy, and pale edge strength.
internal val agentAvatarPatterns = listOf(
    // Close portrait with a cyan background
    AgentAvatarPattern(1f, 0.086f,
        "0000030020a0070a0060900603003000000" +
        "30030c0090c00b0e00e0c00b0b009030030" +
        "b00b0e00d0f00f0f00f0f00f0d00b0b00a0" +
        "d00d0f00f090090c00b090090f00f0e00d0" +
        "60060f00e0704601141170470f00e0b0090" +
        "20020e00e0a01a080060a01a07007010010" +
        "00000300309008071030900801001000000",
        closePortrait = true,
    ),
    // Face crop with a light headband
    AgentAvatarPattern(1f, 0.086f,
        "0000002001090040a005090040300000000" +
        "0300167043d10b0e00b0d10a14803403001" +
        "44033f00c0f00b0f00a0f00c0e00b027013" +
        "b0090d00b0d00a0f00b091171f00c0c1081" +
        "b008072061630327103124123a1081a0080" +
        "30020532325523208402535318215230020" +
        "00000001000430213512043022002000000",
        closePortrait = true,
    ),
    // Standing illustration
    AgentAvatarPattern(0.8824f, 0.103f,
        "0e0010d0040d0050d0050e0040f0000f000" +
        "0f0013a025e10b0e00c0580331c0130f000" +
        "0e002b3072f00a0d0080e00b0940621e011" +
        "1d002f00c0920414411291061f00d058052" +
        "1c013e00a0341230840262421e00a056032" +
        "57032d00a0515310480183261f00c049033" +
        "0d003b1091a405261140a10709407273062",
    ),
    // Chibi portrait
    AgentAvatarPattern(0.6844f, 0.097f,
        "0b0040f00158035860731b0150f0010f000" +
        "0c00449023f00a0f00c0b30a20d0040f000" +
        "0d003c20a1d1091d1091f00e0550430f001" +
        "1a003a10814501245023e00c0f00d01e002" +
        "66052723511930124712d00a0f00e04a032" +
        "1b003841710850007302e00c0b108137023" +
        "0e002c109112211a1140f00c0e10d01d002",
    ),
    // Front view
    AgentAvatarPattern(0.7522f, 0.096f,
        "0f0001c0122a015470440b0050f0010f000" +
        "0f00039025e00e0f00f0c20b11c0040f000" +
        "0e001c20a1f00d0f00d0f00e0750630f001" +
        "3b032f00e0c10a1c1091e00d0e00d01d012" +
        "75062e00c0720527314391081d10b058033" +
        "0d002d00c03532219202a1281f00f03a033" +
        "3a032e00e09308243042c10b1f00f076062",
    ),
    // Profile view
    AgentAvatarPattern(0.8473f, 0.069f,
        "0f0001c0133703329015860722d0110f000" +
        "0f00095082e10e056044b30a1d10a10e001" +
        "2c022f00c0f00e083072a3092f00e059052" +
        "59041a2081d10c1d00c0f00e0f00f068061" +
        "1c0116403383062d10c0b2081f00e059052" +
        "0f0000b10482272d10c1f00f0f00f068052" +
        "0f0000f001b1091d00c0f00e0f00e0a3092",
    ),
    // Back view
    AgentAvatarPattern(0.8818f, 0.059f,
        "0f0000f0011c014480451b0140f0010f000" +
        "0f0001b014d10d1f00f0e10e02a0240f000" +
        "0f00075073f00d0f00f0f00e0930820f000" +
        "3b022f00e0f00f0f00f0f00f0f00e03b032" +
        "1c002d00c0f00f0f00f0f00f0d00c01c003" +
        "2b023e10d1f00f0f00f0f00f0e10d13a023" +
        "68052f00c0f00d0f00d0f00d0f00d095072",
    ),
    // 3D chibi
    AgentAvatarPattern(0.7382f, 0.079f,
        "00200001000400225121044020140000100" +
        "000000300192091e00e0700600430200000" +
        "1001071071f00f0e00d0c00a01321200100" +
        "30030d00d0c00c040530504403122100200" +
        "60050b00a07047000b0000c003032000200" +
        "f00f0f00f08027000a00009002121100300" +
        "f00f0d00c07007020020004000280100900",
    ),
    // Reclining chibi
    AgentAvatarPattern(0.6725f, 0.097f,
        "0f0002b01448034490341a0150e00449034" +
        "370141b005c10b1f00e0d10d13903538014" +
        "1d00485072f00e0f00d0f00e0b209164053" +
        "0d005c10b1c11b0d01a0d11b1f00d0b20b1" +
        "39022d10c0452235322243332e00c0d00a0" +
        "4a033d0070192020480151840f00e0f00e0" +
        "a4072e00b0253121441290190f00c0f00b0",
    ),
)
