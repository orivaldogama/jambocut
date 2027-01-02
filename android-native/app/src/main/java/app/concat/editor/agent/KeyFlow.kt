// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

/**
 * The third-party key flow as a state machine, pure so the unit tests
 * pin it down: paste a key, it is validated against the provider and
 * the account's models come back, and choosing a model is what saves
 * the key - there is no loose save button to forget or mistrust. A
 * key already saved starts at [Saved]; changing its model fetches the
 * list again with that key, replacing it goes back to pasting.
 */
sealed interface KeyFlowState {
    data object NoKey : KeyFlowState
    /** Validating; [resume] is where cancelling returns to. */
    data class Validating(val resume: KeyFlowState = NoKey) : KeyFlowState
    data class Valid(val models: List<ProviderModel>, val keySaved: Boolean = false) : KeyFlowState

    /** Key validated and stored, no model chosen yet: shown, never silent. */
    data object KeySaved : KeyFlowState
    data class Invalid(val message: String) : KeyFlowState
    data class Saved(val model: String) : KeyFlowState
}

sealed interface KeyFlowEvent {
    data class SubmitKey(val blank: Boolean) : KeyFlowEvent
    data object FetchModels : KeyFlowEvent
    data class ValidationSucceeded(val models: List<ProviderModel>) : KeyFlowEvent
    data class ValidationFailed(val message: String) : KeyFlowEvent
    data object CancelValidation : KeyFlowEvent
    data class ChooseModel(val id: String) : KeyFlowEvent
    data class ChooseManualModel(val id: String) : KeyFlowEvent
    data object ReplaceKey : KeyFlowEvent
    data object RemoveKey : KeyFlowEvent
}

object KeyFlow {
    fun initial(hasKey: Boolean, model: String?): KeyFlowState = when {
        !hasKey -> KeyFlowState.NoKey
        model.isNullOrBlank() -> KeyFlowState.KeySaved
        else -> KeyFlowState.Saved(model)
    }

    fun reduce(state: KeyFlowState, event: KeyFlowEvent): KeyFlowState = when (event) {
        is KeyFlowEvent.SubmitKey ->
            if (event.blank) {
                state
            } else {
                when (state) {
                    KeyFlowState.NoKey, is KeyFlowState.Invalid -> KeyFlowState.Validating()
                    else -> state
                }
            }
        KeyFlowEvent.FetchModels ->
            if (state is KeyFlowState.Saved || state == KeyFlowState.KeySaved) {
                KeyFlowState.Validating(resume = state)
            } else {
                state
            }
        is KeyFlowEvent.ValidationSucceeded ->
            if (state is KeyFlowState.Validating) {
                KeyFlowState.Valid(event.models.distinctBy { it.id }, keySaved = true)
            } else {
                state
            }
        is KeyFlowEvent.ValidationFailed ->
            if (state is KeyFlowState.Validating) KeyFlowState.Invalid(event.message) else state
        KeyFlowEvent.CancelValidation ->
            if (state is KeyFlowState.Validating) state.resume else state
        is KeyFlowEvent.ChooseModel ->
            if (state is KeyFlowState.Valid && state.models.any { it.id == event.id }) {
                KeyFlowState.Saved(event.id)
            } else {
                state
            }
        is KeyFlowEvent.ChooseManualModel -> {
            val id = event.id.trim()
            if (state is KeyFlowState.Valid && id.isNotEmpty()) KeyFlowState.Saved(id) else state
        }
        KeyFlowEvent.ReplaceKey ->
            if (state is KeyFlowState.Saved || state == KeyFlowState.KeySaved) {
                KeyFlowState.NoKey
            } else {
                state
            }
        KeyFlowEvent.RemoveKey -> KeyFlowState.NoKey
    }
}
