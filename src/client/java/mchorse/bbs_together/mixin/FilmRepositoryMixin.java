package mchorse.bbs_together.mixin;

import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.utils.repos.FilmRepository;
import mchorse.bbs_together.network.FilmTransferClient;
import mchorse.bbs_together.network.TogetherClientNetwork;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

@Mixin(FilmRepository.class)
public class FilmRepositoryMixin
{
    @Inject(method = "load", at = @At("HEAD"), cancellable = true, remap = false)
    private void bbs$reviewRemoteFilm(String id, Consumer<Film> callback, CallbackInfo ci)
    {
        if (callback == null || !TogetherClientNetwork.isConnected() || MinecraftClient.getInstance().isIntegratedServerRunning())
        {
            return;
        }

        MapType data = TogetherClientNetwork.cachedFilmData(id);
        Film cached = bbs$readFilm(id, data);

        if (cached == null)
        {
            // A Together connection always uses the reviewed route, including paste readback.
            ci.cancel();
            FilmTransferClient.open(id, approved -> callback.accept(bbs$readFilm(id, approved)));
            return;
        }

        ci.cancel();
        TogetherClientNetwork.beginCachedFilmLoad(id);

        try
        {
            callback.accept(cached);
        }
        finally
        {
            TogetherClientNetwork.endCachedFilmLoad();
        }
    }

    @Unique
    private static Film bbs$readFilm(String id, MapType data)
    {
        if (data == null)
        {
            return null;
        }

        try
        {
            Film film = new Film();
            film.setId(id);
            film.fromData(data);
            return film;
        }
        catch (RuntimeException ignored)
        {
            return null;
        }
    }
}
