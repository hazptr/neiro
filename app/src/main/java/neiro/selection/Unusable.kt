package neiro.selection

/** In a selection's bar: an action that does nothing for what is selected. It is greyed, so the others stay put. */
object Unusable : () -> Unit {
    override fun invoke() = Unit
}
