// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor

/**
 * Installed builds carry no smoke code: the CI export drive lives in
 * src/ciSmoke, compiled only with -Psmoke=true. This stub delegates by
 * reflection when that class exists and does nothing otherwise.
 */
object Smoke {
    fun run(app: ConcatApplication) {
        if (!BuildConfig.SMOKE) return
        runCatching {
            val cls = Class.forName("app.concat.editor.SmokeCi")
            cls.getField("INSTANCE").get(null)
                .let { cls.getMethod("run", ConcatApplication::class.java).invoke(it, app) }
        }
    }
}
