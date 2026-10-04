export function notificationAction(action) {
  switch (action) {
    case 'DROP':
      return { nativeAction: 'DISMISS', shouldCancelNotification: true };
    case 'DEFER':
      return { nativeAction: 'DISMISS_FOR_NOW', shouldCancelNotification: true };
    case 'AUTO_HANDLE':
      return { nativeAction: 'DIRECT_REPLY', shouldCancelNotification: true };
    case 'INTERRUPT':
    default:
      return { nativeAction: 'LEAVE_VISIBLE', shouldCancelNotification: false };
  }
}
