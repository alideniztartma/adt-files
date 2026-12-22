package com.alideniz.adtfiles.archive

/** Aynı denetimler, yerel/üçüncü taraf kitaplık isteyen sıkıştırıcılarla. */
class XzZstdRoundTripTest : TarRoundTripTest() {
    override val tarTypes = listOf(ArchiveType.TAR_XZ, ArchiveType.TAR_ZST)
    override val singleTypes = listOf(ArchiveType.XZ, ArchiveType.ZST)
}
