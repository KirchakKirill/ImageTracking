package com.example.imagetracking

import com.google.ar.core.AugmentedImageDatabase
import com.google.ar.core.Session

class AugmentedImageDatabaseProvider {

    fun createForSession(session: Session, image: ImageModel): AugmentedImageDatabase {
        return AugmentedImageDatabase(session).apply {
            ImageDao(this).insertImage(image)
        }
    }
}