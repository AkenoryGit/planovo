@file:OptIn(ExperimentalMultiplatform::class)

package com.akenory.planovo.sync

/**
 * Метод под замком объекта — на Android (JVM) это `@Synchronized`, как было до переноса в общий код; на iPhone
 * замка нет: там эти хранилища и `FamilySync` работают в главном потоке (MainScope).
 */
@OptionalExpectation
@Target(AnnotationTarget.FUNCTION)
expect annotation class JvmSynchronized()
