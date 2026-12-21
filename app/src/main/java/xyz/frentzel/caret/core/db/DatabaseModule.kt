package xyz.frentzel.caret.core.db

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): CaretDatabase =
        Room.databaseBuilder(
            context,
            CaretDatabase::class.java,
            CaretDatabase.DATABASE_NAME
        )
            .build()

    @Provides
    fun provideHostDao(db: CaretDatabase) = db.hostDao()

    @Provides
    fun provideCredentialDao(db: CaretDatabase) = db.credentialDao()

    @Provides
    fun provideGroupDao(db: CaretDatabase) = db.groupDao()
}
