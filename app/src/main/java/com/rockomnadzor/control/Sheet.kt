package com.rockomnadzor.control

/** Окно, выезжающее сверху вслед за пальцем: пункт управления или уведомления. */
interface Sheet {
    var backdrop: Glass?
    /** Фон уже размывает сама система. */
    var blurred: Boolean

    /** Палец тянет окно: [fraction] от 0 (не видно) до 1 (открыто). */
    fun follow(fraction: Float)

    /** Палец отпущен: доехать до конца или уехать обратно. */
    fun settle(open: Boolean)
}
