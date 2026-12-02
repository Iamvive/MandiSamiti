package com.appwork.mandisamiti.data.auth

import com.appwork.mandisamiti.domain.model.ShopProfile
import com.appwork.mandisamiti.domain.repository.ShopProfileRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock

class AuthRepository(
    private val api: AuthApi,
    private val sessionStore: SessionStore,
    private val shopProfileRepository: ShopProfileRepository,
    private val wiper: LocalDataWiper,
    private val clock: Clock = Clock.System,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    suspend fun checkPhone(phone: String): Result<Boolean> = api.checkPhone(phone)

    suspend fun requestOtp(phone: String, purpose: OtpPurpose): Result<OtpSent> = api.requestOtp(phone, purpose)

    suspend fun verifyOtp(phone: String, purpose: OtpPurpose, code: String): Result<OtpPass> =
        api.verifyOtp(phone, purpose, code)

    suspend fun signup(phone: String, shopName: String, ownerName: String, mandiName: String, mpin: String, pass: String? = null): Result<Session> =
        api.signup(phone, shopName, ownerName, mandiName, mpin, pass).mapCatchingSuspend { adopt(it, phone) }

    suspend fun login(phone: String, mpin: String, pass: String? = null): Result<Session> =
        api.login(phone, mpin, pass).mapCatchingSuspend { adopt(it, phone) }

    suspend fun resetMpin(phone: String, resetPass: String, newMpin: String): Result<Session> =
        api.resetMpin(phone, resetPass, newMpin).mapCatchingSuspend { adopt(it, phone) }

    /**
     * Makes the server's shop the local one: wipes foreign/demo data, saves the profile, then the session.
     * Fails with [AuthError.UnsyncedOtherShop] (nothing changed) if another server shop has unsynced rows here.
     */
    // NonCancellable: a wipe without the profile and session that follow it leaves the phone half switched.
    private suspend fun adopt(dto: AuthSessionDto, phone: String): Session = withContext(ioDispatcher + NonCancellable) {
        val shop = dto.shop
        // A signed-in shop is a server shop, even if an older profile edit cleared its mark.
        sessionStore.current()?.takeIf { it.refreshToken != LOCAL_OFFLINE_TOKEN }?.let { wiper.markServerShop(it.shopId) }
        // Read before any wipe: profile edits and shop settings live only on this phone.
        val local = shopProfileRepository.getShopProfileStream().first()
        // The local DB may hold several profile rows (e.g. shop_default + shop_mathura_default): any foreign row means wipe,
        // unless another server shop still has unsynced entries here: then refuse and change nothing.
        // Legacy demo profiles (sync_status = 0) are wiped regardless.
        // Same phone under a new server shop id (e.g. the server was reset): same business, so keep its entries and re-push them.
        var rehome = false
        if (wiper.hasDataOutsideShop(shop.id)) {
            if (wiper.hasUnsyncedServerShopDataOutside(shop.id)) {
                if (!wiper.foreignShopsAllHavePhone(shop.id, shop.phoneNumber ?: phone)) throw AuthError.UnsyncedOtherShop
                rehome = true
            } else {
                wiper.wipeAll()
            }
        }
        val now = clock.now().toEpochMilliseconds()
        val sameBusiness = local?.takeIf { it.id == shop.id || rehome }
        shopProfileRepository.saveShopProfile(
            sameBusiness?.copy(
                id = shop.id,
                phoneNumber = shop.phoneNumber ?: phone,
                pinHash = "",
                updatedAt = now,
                syncStatus = 1,
                address = sameBusiness.address ?: shop.address,
                gstin = sameBusiness.gstin ?: shop.gstin,
                licenceNo = sameBusiness.licenceNo ?: shop.licenceNo,
            ) ?: ShopProfile(
                id = shop.id,
                shopName = shop.shopName,
                ownerName = shop.ownerName ?: "",
                mandiName = shop.mandiName ?: "",
                phoneNumber = shop.phoneNumber ?: phone,
                pinHash = "",
                createdAt = now,
                updatedAt = now,
                syncStatus = 1,
                address = shop.address,
                gstin = shop.gstin,
                licenceNo = shop.licenceNo,
            )
        )
        if (rehome) wiper.rehomeForeignRowsTo(shop.id)
        Session(shop.id, dto.accessToken, dto.refreshToken).also { sessionStore.save(it) }
    }

    /** Like Result.mapCatching but for suspend transforms; CancellationException is rethrown, not captured. */
    private suspend fun <T, R> Result<T>.mapCatchingSuspend(transform: suspend (T) -> R): Result<R> =
        fold(
            onSuccess = {
                try {
                    Result.success(transform(it))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            },
            onFailure = { Result.failure(it) },
        )
}
