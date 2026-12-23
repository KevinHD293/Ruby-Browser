package vn.tp.yue.car

import com.google.android.apps.auto.sdk.CarActivityService

/**
 * Legacy projection service: makes Ruby appear in Android Auto app lists on
 * head units / AA versions that enumerate CATEGORY_PROJECTION services
 * (the "old school" trick used by CarWeb and the original AABrowser).
 */
class YueCarService : CarActivityService() {
    override fun getCarActivity(): Class<out com.google.android.apps.auto.sdk.CarActivity> =
        YueCarActivityAuto::class.java
}
