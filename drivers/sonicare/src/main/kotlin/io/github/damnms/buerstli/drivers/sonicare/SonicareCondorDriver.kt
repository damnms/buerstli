package io.github.damnms.buerstli.drivers.sonicare

import io.github.damnms.buerstli.domain.Advertisement
import io.github.damnms.buerstli.domain.BrushLink
import io.github.damnms.buerstli.domain.BrushModel
import io.github.damnms.buerstli.domain.BrushSession
import io.github.damnms.buerstli.domain.Capabilities
import io.github.damnms.buerstli.domain.SupportLevel
import io.github.damnms.buerstli.domain.ToothbrushDriver

/**
 * Philips Sonicare models with the newer "Condor" protocol, e.g. the 7100 (HX742X). Experimental
 * and read-only; see docs/SONICARE.md.
 */
object SonicareCondorDriver : ToothbrushDriver {
    override val model = BrushModel(brand = "Philips", name = "Sonicare")
    override val supportLevel = SupportLevel.EXPERIMENTAL
    override val capabilities = Capabilities(modes = emptyList(), history = SupportLevel.EXPERIMENTAL)
    override val mayNeedPairing = true

    private const val PHILIPS_COMPANY_ID = 477

    /** By the service, or by the name of the protocol, which these brushes broadcast as text. */
    override fun recognizes(advertisement: Advertisement): Boolean {
        val condor = SonicareCodec.CONDOR_SERVICE in advertisement.serviceUuids ||
            advertisement.manufacturerData[PHILIPS_COMPANY_ID]?.decodeToString()?.startsWith("Condor") == true
        return condor && SonicareCodec.SERVICE !in advertisement.serviceUuids
    }

    override fun open(link: BrushLink): BrushSession = SonicareCondorSession(link)
}
