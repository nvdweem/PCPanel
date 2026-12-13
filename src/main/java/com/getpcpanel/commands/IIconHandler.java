package com.getpcpanel.commands;

import java.util.Optional;

import com.getpcpanel.commands.command.Command;

import com.getpcpanel.util.image.ArgbImage;

public interface IIconHandler<C extends Command> {
    Class<C> getCommandClass();

    Optional<ArgbImage> supplyImage(C cmd);
}
