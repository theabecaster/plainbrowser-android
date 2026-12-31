package com.plainbrowser.uitests

import android.app.assist.AssistStructure.ViewNode
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.util.Log

/** Fills nothing. It says in the log for which field it was asked, by the field's name. */
class CountingAutoFill : AutofillService() {
    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val structure = request.fillContexts.last().structure
        val field = (0 until structure.windowNodeCount).firstNotNullOfOrNull { focused(structure.getWindowNodeAt(it).rootViewNode) }
        Log.i("PlainAutoFill", "asked: ${field?.contentDescription}")
        callback.onSuccess(null)
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) = callback.onSuccess()

    private fun focused(node: ViewNode): ViewNode? = if (node.isFocused) node else (0 until node.childCount).firstNotNullOfOrNull { focused(node.getChildAt(it)) }
}
