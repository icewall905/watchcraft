-- The projector remote's Back key in The Marquee's mpv (loaded by wc-mpv-bridge with --script).
-- With a uosc menu open, Back closes it (ESC is uosc's own close key); otherwise Back stops the film.
mp.add_key_binding(nil, 'back', function()
    if mp.get_property_native('user-data/uosc/menu/type') then
        mp.commandv('keypress', 'ESC')
    else
        mp.command('quit')
    end
end)
