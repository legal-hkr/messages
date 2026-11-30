/*
 * Copyright (C) 2007-2008 Esmertec AG.
 * Copyright (C) 2007-2008 The Android Open Source Project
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
 * The MIME content types the codec compares against, from AOSP Messaging's `util/ContentType` (only these; the rest of that class is UI helpers).
 */
object ContentType {
    const val MMS_MESSAGE = "application/vnd.wap.mms-message"
    const val MMS_MULTIPART_MIXED = "application/vnd.wap.multipart.mixed"
    const val MMS_MULTIPART_RELATED = "application/vnd.wap.multipart.related"
    const val MMS_MULTIPART_ALTERNATIVE = "application/vnd.wap.multipart.alternative"
    const val TEXT_PLAIN = "text/plain"
    const val APP_SMIL = "application/smil"
}
