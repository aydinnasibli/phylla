#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// Listen mode's own voice (Supertonic's "Man 1"), run by ONNX Runtime, which has only a C++ interface here.
/// Used from one thread at a time.
@interface VoiceModel : NSObject
/// `folder`: the voice's files. nil when they can't be opened.
- (nullable instancetype)initWithFolder:(NSString *)folder;
/// The sound (32-bit floats, 44.1 kHz) of a text given as the model's numbers (64-bit); nil when it fails or `stopped` on the way.
- (nullable NSData *)sayIds:(NSData *)ids stopped:(BOOL (^NS_NOESCAPE)(void))stopped;
@end

NS_ASSUME_NONNULL_END
