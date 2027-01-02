// An app in the Dock that plays a sound over and over, for the tests that need something to play:
// clang -fobjc-arc -framework Cocoa mac-player.m
#import <Cocoa/Cocoa.h>

int main(int argc, char **argv) {
    @autoreleasepool {
        [NSApplication sharedApplication];
        [NSApp setActivationPolicy:NSApplicationActivationPolicyRegular];
        NSSound *sound = [[NSSound alloc] initWithContentsOfFile:@(argv[1]) byReference:NO];
        sound.loops = YES;
        [sound play];
        [NSApp activateIgnoringOtherApps:YES];
        [NSApp run];
    }
    return 0;
}
