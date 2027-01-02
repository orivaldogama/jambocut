// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The key flow as a state machine: no key -> validating -> valid (the
 * account's models) or invalid (the provider's cause) -> a model
 * chosen, which is when the key is saved. No loose save button.
 */
class KeyFlowTest {
    private val models = listOf(ProviderModel("gpt-5-mini"), ProviderModel("gpt-5"))

    @Test
    fun `pasting a key and validating reaches the model list`() {
        var state: KeyFlowState = KeyFlowState.NoKey
        state = KeyFlow.reduce(state, KeyFlowEvent.SubmitKey(blank = false))
        assertEquals(KeyFlowState.Validating(), state)
        state = KeyFlow.reduce(state, KeyFlowEvent.ValidationSucceeded(models))
        assertEquals(KeyFlowState.Valid(models), state)
    }

    @Test
    fun `a blank key never starts validating`() {
        assertEquals(
            KeyFlowState.NoKey,
            KeyFlow.reduce(KeyFlowState.NoKey, KeyFlowEvent.SubmitKey(blank = true)),
        )
    }

    @Test
    fun `choosing a listed model is the saved end state`() {
        val valid = KeyFlowState.Valid(models)
        assertEquals(
            KeyFlowState.Saved("gpt-5"),
            KeyFlow.reduce(valid, KeyFlowEvent.ChooseModel("gpt-5")),
        )
    }

    @Test
    fun `choosing a model the account did not list is ignored`() {
        val valid = KeyFlowState.Valid(models)
        assertEquals(valid, KeyFlow.reduce(valid, KeyFlowEvent.ChooseModel("gpt-99")))
    }

    @Test
    fun `a model typed by hand can be chosen when the list misses it`() {
        val valid = KeyFlowState.Valid(models)
        assertEquals(
            KeyFlowState.Saved("vendor/custom-model"),
            KeyFlow.reduce(valid, KeyFlowEvent.ChooseManualModel("  vendor/custom-model  ")),
        )
        assertEquals(valid, KeyFlow.reduce(valid, KeyFlowEvent.ChooseManualModel("   ")))
    }

    @Test
    fun `an invalid key keeps the provider's cause and can retry`() {
        var state: KeyFlowState = KeyFlowState.Validating()
        state = KeyFlow.reduce(state, KeyFlowEvent.ValidationFailed("OpenAI 401: bad key"))
        assertEquals(KeyFlowState.Invalid("OpenAI 401: bad key"), state)
        state = KeyFlow.reduce(state, KeyFlowEvent.SubmitKey(blank = false))
        assertEquals(KeyFlowState.Validating(), state)
    }

    @Test
    fun `cancelling validation returns to no key`() {
        assertEquals(
            KeyFlowState.NoKey,
            KeyFlow.reduce(KeyFlowState.Validating(), KeyFlowEvent.CancelValidation),
        )
    }

    @Test
    fun `a saved key can fetch models again to change the model`() {
        val saved = KeyFlowState.Saved("gpt-5-mini")
        assertEquals(
            KeyFlowState.Validating(resume = saved),
            KeyFlow.reduce(saved, KeyFlowEvent.FetchModels),
        )
    }

    @Test
    fun `replacing or removing a saved key goes back to no key`() {
        val saved = KeyFlowState.Saved("gpt-5-mini")
        assertEquals(KeyFlowState.NoKey, KeyFlow.reduce(saved, KeyFlowEvent.ReplaceKey))
        assertEquals(KeyFlowState.NoKey, KeyFlow.reduce(saved, KeyFlowEvent.RemoveKey))
        assertEquals(
            KeyFlowState.NoKey,
            KeyFlow.reduce(KeyFlowState.Valid(models), KeyFlowEvent.RemoveKey),
        )
    }

    @Test
    fun `events that make no sense in a state leave it alone`() {
        assertEquals(
            KeyFlowState.NoKey,
            KeyFlow.reduce(KeyFlowState.NoKey, KeyFlowEvent.ValidationSucceeded(models)),
        )
        assertEquals(
            KeyFlowState.NoKey,
            KeyFlow.reduce(KeyFlowState.NoKey, KeyFlowEvent.ChooseModel("gpt-5")),
        )
        val saved = KeyFlowState.Saved("gpt-5-mini")
        assertEquals(saved, KeyFlow.reduce(saved, KeyFlowEvent.ValidationFailed("late error")))
    }

    @Test
    fun `cancelling a model fetch returns to the saved key not no key`() {
        var state: KeyFlowState = KeyFlowState.Saved("gpt-5-mini")
        state = KeyFlow.reduce(state, KeyFlowEvent.FetchModels)
        assertTrue(state is KeyFlowState.Validating)
        assertEquals(
            KeyFlowState.Saved("gpt-5-mini"),
            KeyFlow.reduce(state, KeyFlowEvent.CancelValidation),
        )
    }

    @Test
    fun `a valid key with no listed models still takes a manual model`() {
        val valid = KeyFlow.reduce(
            KeyFlowState.Validating(),
            KeyFlowEvent.ValidationSucceeded(emptyList()),
        )
        assertEquals(KeyFlowState.Valid(emptyList(), keySaved = true), valid)
        assertEquals(
            KeyFlowState.Saved("vendor/custom"),
            KeyFlow.reduce(valid, KeyFlowEvent.ChooseManualModel("vendor/custom")),
        )
    }

    @Test
    fun `a saved key without a chosen model shows saved, not a default`() {
        assertEquals(
            KeyFlowState.KeySaved,
            KeyFlow.initial(hasKey = true, model = null),
        )
        val valid = KeyFlow.reduce(
            KeyFlowState.Validating(),
            KeyFlowEvent.ValidationSucceeded(models),
        )
        assertEquals(KeyFlowState.Valid(models, keySaved = true), valid)
    }

    @Test
    fun `the starting state follows what is already saved`() {
        assertEquals(KeyFlowState.NoKey, KeyFlow.initial(hasKey = false, model = "gpt-5-mini"))
        assertEquals(
            KeyFlowState.Saved("gpt-5"),
            KeyFlow.initial(hasKey = true, model = "gpt-5"),
        )
    }
}
