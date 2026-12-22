package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import tachiyomi.domain.category.model.Category

@Serializable
class BackupCategory(
    @ProtoNumber(1) var name: String,
    @ProtoNumber(2) var order: Long = 0,
    @ProtoNumber(3) var id: Long = 0,
    // @ProtoNumber(3) val updateInterval: Int = 0, 1.x value not used in 0.x
    @ProtoNumber(100) var flags: Long = 0,
    // Neiro: the parent category's name (neiro.category.CategoryParents)
    @ProtoNumber(9300) var neiroParent: String? = null,
    // Neiro: the category's own image in the library (neiro.library.ViewImages)
    @ProtoNumber(9301) var neiroImage: neiro.library.BackupViewImage? = null,
    // Neiro: the category's lock in the library, 1 locked, 2 hidden (neiro.library.ViewLocks)
    @ProtoNumber(9302) var neiroLock: Int? = null,
)

val backupCategoryMapper = { category: Category ->
    BackupCategory(
        id = category.id,
        name = category.name,
        order = category.order,
        flags = category.flags,
    )
}
