package fishmod.features.diana

import org.slf4j.LoggerFactory

object DianaTest {

    private val LOG = LoggerFactory.getLogger("FishMod/DianaTest")

    fun log(msg: String) {
        fishmod.utils.debug.FishTrace.log("diana") { msg }
        if (Diana.testMode) LOG.info(msg)
    }
}
