package me.yamtom.ymcadventure.core;

/**
 * Стан життєвого циклу сезонного івенту.
 */
public enum EventLifecycleState {
    /** До настання дати старту ({@code now < start}). */
    SCHEDULED,
    /** Активна фаза події ({@code start <= now < end}). */
    ACTIVE,
    /** Одноразовий перехід у фінальний епілог ({@code now >= end}). */
    EPILOGUE,
    /** Постійний режим після завершення події (регулярні замовлення та живе поселення). */
    PERSISTENT,
    /** Примусово призупинено адміністратором. */
    PAUSED
}
