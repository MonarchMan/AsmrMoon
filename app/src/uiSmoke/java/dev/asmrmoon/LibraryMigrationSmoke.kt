package dev.asmrmoon

import android.content.Context
import android.content.res.AssetManager
import androidx.room.Room
import dev.asmrmoon.data.local.database.LibraryDatabase
import dev.asmrmoon.data.local.entity.*
import dev.asmrmoon.model.MediaType
import dev.asmrmoon.model.newDeviceId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/** 在独立验收包中按已发布的 v6 结构创建临时库。旧数据不能通过当前版本的 DAO 写入。 */
private fun SmokeApp.seedLibraryV6(name: String, assets: AssetManager) {
    val schema = assets.open("${LibraryDatabase::class.java.name}/6.json").bufferedReader().use {
        JSONObject(it.readText()).getJSONObject("database")
    }
    check(schema.getInt("version") == 6)
    openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
        val tables = schema.getJSONArray("entities")
        for (i in 0 until tables.length()) {
            val table = tables.getJSONObject(i)
            db.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        db.execSQL("INSERT INTO favorites VALUES ('/收藏.wav','AUDIO',101)")
        db.execSQL("INSERT INTO offline VALUES ('/下载.wav','content://sample/1','下载.wav',40,102,'','1',40,100)")
        db.execSQL("INSERT INTO subscriptions VALUES ('rule',NULL,'/合集','all',3,1,1,103,NULL)")
        db.execSQL("INSERT INTO subscription_files VALUES ('rule','/合集/曲目.wav',80,103)")
        db.execSQL("INSERT INTO transfers VALUES ('task','/合集','FOLDER',NULL,104,'paused',NULL,2,'rule',105)")
        db.execSQL("INSERT INTO transfer_files VALUES ('task','/合集/曲目.wav',80,103,'paused',NULL,1,104,32,80,104)")
        db.version = 6
    }
}

/** 从 v6 升级并重开 v7。六张旧表均需保留，新增的目录和媒体关联必须可写、可回读。 */
fun SmokeApp.verifyLibraryMigration(assets: AssetManager, report: (String) -> Unit) = runBlocking(Dispatchers.IO) {
    check(packageName == "dev.asmrmoon.uitest")
    val name = "migration-${UUID.randomUUID()}.db"
    val folder = DeviceFolder(newDeviceId(), "sample", "folder", "合集")
    val media = DeviceMedia(newDeviceId(), "sample", "item", "曲目.wav", MediaType.AUDIO, folderId = folder.id)
    try {
        // 1、用旧版建表语句和身份哈希建库，不借用正常应用正在使用的资料库。
        report("按导出结构创建 v6 资料库")
        seedLibraryV6(name, assets)
        // 2、只注册待测的单步迁移，禁止任何破坏性回退掩盖数据丢失。
        report("通过 Room 升级并核对原有收藏、下载、暂停断点及订阅")
        val db = Room.databaseBuilder(this@verifyLibraryMigration, LibraryDatabase::class.java, name)
            .addMigrations(LibraryDatabase.FROM_6_TO_7).build()
        try {
            check(db.favorites().observe().first().single() == Favorite("/收藏.wav", MediaType.AUDIO, 101))
            val offline = db.offline()
            check(offline.files().single() == Offline("/下载.wav", "content://sample/1", "下载.wav", 40, 102, "", "1", 40, 100))
            check(offline.subscriptions().first().single() == Subscription("rule", null, "/合集", initialized = true, checkedAt = 103))
            check(offline.observed("rule").single() == SeenFile("rule", "/合集/曲目.wav", 80, 103))
            check(offline.tasks().first().single() == Transfer("task", "/合集", MediaType.FOLDER, null, 104,
                "paused", priority = 2, subscriptionId = "rule", pausedAt = 105))
            check(offline.children("task").single() == TransferFile("task", "/合集/曲目.wav", 80, 103,
                "paused", priority = 1, pausedAt = 104, downloadedBytes = 32, totalBytes = 80, updatedAt = 104))
            report("向升级后的本地媒体索引写入目录和文件")
            db.deviceMedia().saveFolder(folder)
            db.deviceMedia().save(media)
        } finally {
            db.close()
        }
        // 3、关闭后重新读取，确保新表写入已经持久化。
        report("重开数据库检查本地媒体索引与目录关联")
        val reopened = Room.databaseBuilder(this@verifyLibraryMigration, LibraryDatabase::class.java, name).build()
        try {
            check(reopened.deviceMedia().folder(folder.id) == folder)
            check(reopened.deviceMedia().find(media.id) == media)
        } finally {
            reopened.close()
        }
    } finally {
        deleteDatabase(name)
    }
}
