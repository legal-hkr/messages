/*
 * Copyright (C) 2007 Esmertec AG.
 * Copyright (C) 2007 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported to Kotlin for Wiadomości (sh.hnet.messages) from AOSP Messaging's mmslib.
 */

package sh.hnet.messages.mms.pdu

/**
 * The body of a multipart MMS: its parts in order.
 */
class PduBody {
    private val parts = ArrayList<PduPart>()

    /** Appends [part] to the end of this body; always true. */
    fun addPart(part: PduPart): Boolean = parts.add(part)

    /** Inserts [part] at [index]. */
    fun addPart(index: Int, part: PduPart) {
        parts.add(index, part)
    }

    /** Removes all of the parts. */
    fun removeAll() {
        parts.clear()
    }

    /** The part at [index]. */
    fun getPart(index: Int): PduPart = parts[index]

    /** The number of parts. */
    val partsNum: Int get() = parts.size
}
